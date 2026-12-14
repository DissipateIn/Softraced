package dev.softraced.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Built-in per-face colours for blocks whose faces clearly differ (logs, crafting table, furnace...). Values are approximate sRGB
 * averages of the vanilla textures, used for GI hit shading. {top, bottom, side} as 0xRRGGBB. Biome-tinted blocks are intentionally absent.
 */
public final class FaceColors {
    private FaceColors() {}
    public static final Map<String, int[]> TABLE = new HashMap<>();
    private static void put(String k, int top, int bottom, int side) { TABLE.put(k, new int[]{top, bottom, side}); }
    static {
        String[][] logs = {{"oak", "B8945F", "6C5331"}, {"spruce", "7A5A34", "3A2813"}, {"birch", "C8B77A", "D5D1C6"}, {"jungle", "A87F4D", "564419"},
                {"acacia", "AB5D3A", "686054"}, {"dark_oak", "49371E", "3C2E12"}, {"mangrove", "9E6A48", "5E3A2A"}, {"cherry", "D7A9A0", "3B2229"}, {"pale_oak", "D8D1C7", "5A5148"}};
        for (String[] l : logs) {
            int top = Integer.parseInt(l[1], 16), side = Integer.parseInt(l[2], 16);
            put("minecraft:" + l[0] + "_log", top, top, side); put("minecraft:stripped_" + l[0] + "_log", top, top, top);
            put("minecraft:" + l[0] + "_wood", side, side, side);
        }
        put("minecraft:crafting_table", 0xB9935A, 0x9D7C4C, 0x7A5330);
        put("minecraft:furnace", 0x7D7D7D, 0x7D7D7D, 0x808080);
        put("minecraft:blast_furnace", 0x6A6A6E, 0x6A6A6E, 0x6F6F73);
        put("minecraft:smoker", 0x7E7468, 0x7E7468, 0x80766A);
        put("minecraft:tnt", 0xC8B79A, 0xC8B79A, 0xC03A2B);
        put("minecraft:hay_block", 0xC8A233, 0xC8A233, 0xB58A1F);
        put("minecraft:bookshelf", 0xB9935A, 0xB9935A, 0x6B4E2C);
        put("minecraft:pumpkin", 0xC47B1C, 0xC47B1C, 0xC8721A);
        put("minecraft:melon", 0x8CB02B, 0x8CB02B, 0x6C8B22);
        put("minecraft:sandstone", 0xDBCFA0, 0xDBCFA0, 0xD8CB9A);
        put("minecraft:red_sandstone", 0xB4562A, 0xB4562A, 0xB05328);
        put("minecraft:bone_block", 0xDAD6C0, 0xDAD6C0, 0xE0DCC8);
        put("minecraft:quartz_pillar", 0xECE6DF, 0xECE6DF, 0xE6E0D8);
        put("minecraft:basalt", 0x4A4A50, 0x4A4A50, 0x3E3E44);
        put("minecraft:mycelium", 0x6F6265, 0x7A5B3D, 0x5F5360);
        put("minecraft:podzol", 0x5A3F1D, 0x7A5B3D, 0x6A4E2A);
        put("minecraft:dried_kelp_block", 0x3A4A2A, 0x3A4A2A, 0x2C3A20);
        put("minecraft:target", 0xE0D7C8, 0xE0D7C8, 0xD6C7B2);
        put("minecraft:jukebox", 0x5A3A29, 0x6A4A30, 0x6A4A30);
        put("minecraft:note_block", 0x6A4A30, 0x6A4A30, 0x6A4A30);
    }
}
