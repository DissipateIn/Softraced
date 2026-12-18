package dev.softraced.vitrail;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkMemoryBarrier;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;

/**
 * The only class that touches Vitrail (LGPL-3.0, Minecraft 26.2, native Vulkan renderer).
 *
 * Vitrail allocates the pack's {@code bufferObject.N} storage buffers itself, on the Vulkan device, and looks them up by
 * the GLSL block name through the public {@code StorageBuffers.bound(name)}. It has no upload API, so this class does the
 * upload the way Vulkan wants it: a host-visible staging buffer, then {@code vkCmdCopyBuffer} into Vitrail's buffer,
 * with a barrier on each side, recorded on the game's own command buffer (the same one Vitrail records its fills on).
 *
 * Vitrail's classes are reached by reflection, so Softraced needs no Vitrail jar to compile and survives Vitrail
 * renaming internals: a failure is reported once and Softraced goes idle instead of crashing the game.
 */
public final class VitrailBridge {
    private VitrailBridge() {}

    /** GLSL block name of each SSBO binding (see pack/shaders/softraced/sr_buffers.glsl). */
    private static final String[] BLOCKS = {null, null, "SrFaces", "SrShapes", "SrBrickIndex", "SrOccupancy", "SrBlockIds", "SrScene", "SrPalette"};

    /** The pack's buffers as Vitrail allocated them. A new instance means a new allocation (pack reload). */
    public static final class Holder {
        final long[] buffer = new long[BLOCKS.length];
        final long[] size = new long[BLOCKS.length];
        boolean same(Holder o) { return Arrays.equals(buffer, o.buffer) && Arrays.equals(size, o.size); }
    }

    private static Holder current;
    private static boolean resolved, broken;
    private static Method mBound, mBoundBuffer, mBoundRange, mDeviceBackend, mEncoderBackend, mCommandBuffer, mEndPass, mDestroyLater;

    private static void resolve() throws ReflectiveOperationException {
        if (resolved) return;
        Class<?> sb = Class.forName("dev.vitrail.render.storage.StorageBuffers");
        mBound = sb.getMethod("bound", String.class);
        Class<?> bound = Class.forName("dev.vitrail.render.storage.StorageBuffers$Bound");
        mBoundBuffer = bound.getMethod("buffer");
        mBoundRange = bound.getMethod("range");
        mDeviceBackend = Class.forName("dev.vitrail.mixin.access.GpuDeviceAccessor").getMethod("vitrail$backend");
        mEncoderBackend = Class.forName("dev.vitrail.mixin.access.CommandEncoderAccessor").getMethod("vitrail$backend");
        mCommandBuffer = Class.forName("dev.vitrail.mixin.access.VulkanCommandEncoderAccessor").getMethod("vitrail$commandBuffer");
        Class<?> rec = Class.forName("dev.vitrail.render.storage.GpuRecording");
        mEndPass = rec.getMethod("endPass", CommandEncoder.class);
        mDestroyLater = rec.getMethod("destroyLater", Runnable.class);
        resolved = true;
    }

    /** The pack's Softraced SSBOs, or null when Vitrail is absent, no pack is loaded or the pack declares none of them. */
    public static synchronized Holder holder() {
        if (broken) return null;
        try {
            resolve();
            Holder h = new Holder();
            boolean any = false;
            for (int i = 0; i < BLOCKS.length; i++) {
                if (BLOCKS[i] == null) continue;
                Object b = mBound.invoke(null, BLOCKS[i]);
                if (b == null) continue;
                h.buffer[i] = (Long) mBoundBuffer.invoke(b);
                h.size[i] = (Long) mBoundRange.invoke(b);
                any = true;
            }
            if (!any) { current = null; return null; }
            if (current == null || !current.same(h)) current = h;      // keep the same instance while nothing changed
            return current;
        } catch (ReflectiveOperationException | LinkageError e) {
            broken = true;
            throw new IllegalStateException("Vitrail API not found (a different Vitrail version?): " + e, e);
        }
    }

    /** Size in bytes of SSBO {@code index}, or -1 if the pack does not declare it. */
    public static long sizeOf(Holder h, int index) { return h.buffer[index] == 0 ? -1 : h.size[index]; }

    /** Copies {@code data} (exactly the buffer's size) into SSBO {@code index}. Render/game thread only. */
    public static void write(Holder h, int index, ByteBuffer data) {
        if (h.buffer[index] == 0) throw new IllegalStateException("SSBO " + index + " not declared by the pack");
        long n = data.remaining();
        if (h.size[index] != n) throw new IllegalStateException("SSBO " + index + " is " + h.size[index] + " bytes in the pack but Softraced has " + n);
        writeRange(h, index, 0L, data);
    }

    /** Copies a compact staging payload into a byte range of the pack SSBO. */
    public static void writeRange(Holder h, int index, long offset, ByteBuffer data) {
        if (h.buffer[index] == 0) throw new IllegalStateException("SSBO " + index + " not declared by the pack");
        long n = data.remaining();
        if (offset < 0L || n <= 0L || offset > h.size[index] - n)
            throw new IllegalArgumentException("SSBO " + index + " range " + offset + "+" + n + " exceeds " + h.size[index]);
        try {
            copy(h.buffer[index], offset, data, n);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void copy(long dst, long dstOffset, ByteBuffer data, long n) throws ReflectiveOperationException {
        GpuDevice device = RenderSystem.tryGetDevice();
        if (device == null) throw new IllegalStateException("no GPU device");
        if (!(mDeviceBackend.invoke(device) instanceof VulkanDevice vulkan)) throw new IllegalStateException("the game is not on the Vulkan backend");
        CommandEncoder encoder = device.createCommandEncoder();
        mEndPass.invoke(null, encoder);                                  // transfers cannot sit inside a render pass
        if (!(mEncoderBackend.invoke(encoder) instanceof VulkanCommandEncoder vce)) throw new IllegalStateException("no Vulkan command encoder");
        VkCommandBuffer cmd = (VkCommandBuffer) mCommandBuffer.invoke(vce);
        if (cmd == null) throw new IllegalStateException("no Vulkan command buffer");

        long vma = vulkan.vma();
        long staging, allocation;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bi = VkBufferCreateInfo.calloc(stack).sType$Default();
            bi.size(n);
            bi.usage(VK12.VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
            bi.sharingMode(VK12.VK_SHARING_MODE_EXCLUSIVE);
            VmaAllocationCreateInfo ai = VmaAllocationCreateInfo.calloc(stack);
            ai.usage(7);                                                  // VMA_MEMORY_USAGE_AUTO
            ai.flags(0x4 | 0x400);                                        // MAPPED | HOST_ACCESS_SEQUENTIAL_WRITE
            LongBuffer bufP = stack.callocLong(1);
            PointerBuffer allocP = stack.callocPointer(1);
            VmaAllocationInfo info = VmaAllocationInfo.calloc(stack);
            VulkanUtils.crashIfFailure(vulkan, Vma.vmaCreateBuffer(vma, bi, ai, bufP, allocP, info), "softraced staging buffer");
            staging = bufP.get(0);
            allocation = allocP.get(0);
            long mapped = info.pMappedData();
            if (mapped == 0L) throw new IllegalStateException("staging buffer is not mapped");
            MemoryUtil.memCopy(MemoryUtil.memAddress(data), mapped, n);
            Vma.vmaFlushAllocation(vma, allocation, 0L, VK12.VK_WHOLE_SIZE);

            // earlier shader reads/writes -> this transfer
            VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack).sType$Default();
            pre.srcAccessMask(VK12.VK_ACCESS_MEMORY_READ_BIT | VK12.VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK12.VK_ACCESS_TRANSFER_WRITE_BIT);
            VK12.vkCmdPipelineBarrier(cmd, VK12.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK12.VK_PIPELINE_STAGE_TRANSFER_BIT, 0, pre, null, null);

            VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack).srcOffset(0L).dstOffset(dstOffset).size(n);
            VK12.vkCmdCopyBuffer(cmd, staging, dst, region);

            // this transfer -> every later shader read
            VkMemoryBarrier.Buffer post = VkMemoryBarrier.calloc(1, stack).sType$Default();
            post.srcAccessMask(VK12.VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK12.VK_ACCESS_MEMORY_READ_BIT | VK12.VK_ACCESS_MEMORY_WRITE_BIT);
            VK12.vkCmdPipelineBarrier(cmd, VK12.VK_PIPELINE_STAGE_TRANSFER_BIT, VK12.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, post, null, null);
        }
        final long s = staging, a = allocation;
        mDestroyLater.invoke(null, (Runnable) () -> Vma.vmaDestroyBuffer(vma, s, a));   // after the frames that may still read it
    }
}
