package dev.softraced.core;
import java.io.*;
public final class PackSelfTest {
    public static void main(String[] a) throws Exception {
        var l = LightDefinitions.parse(new FileReader(a[0]));
        System.out.println("light entries: " + l.size());
        var t = l.lookup("minecraft:torch", null);
        System.out.println("torch: " + t);
        System.out.println("campfire lit: " + l.lookup("minecraft:campfire", "minecraft:campfire[lit=true]"));
        var c = PackConfig.parse(new FileReader(a[1]));
        System.out.println("pack: enabled=" + c.enabled + " mode=" + c.lightingMode + " alpha=" + c.alphaMode + " maxLights=" + c.maxLights);
        if (l.size() < 10 || t == null) System.exit(1);

        var nativeLights = LightDefinitions.parse(new StringReader(
            "{\"format\":\"softraced\",\"lights\":{\"minecraft:test_lamp\":{\"color\":\"#ff8040\",\"intensity\":200,\"radius\":12,\"traced\":true}}}"));
        var lamp = nativeLights.lookup("minecraft:test_lamp", null);
        if (lamp == null || lamp.radius() != 12f || lamp.intensity() != 200f) System.exit(1);
        System.out.println("native light format: ok");
    }
}
