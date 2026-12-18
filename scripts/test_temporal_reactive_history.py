"""Source-contract tests for conservative animated-surface temporal rejection."""

from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SHADERS = ROOT / "pack" / "shaders"


class ReactiveTemporalHistoryTests(unittest.TestCase):
    def read(self, relative):
        return (SHADERS / relative).read_text(encoding="utf-8")

    def test_material_history_rejects_reactive_current_and_previous_surfaces(self):
        source = self.read("softraced/sr_material.glsl")
        self.assertIn("bool srMaterialIsReactive(vec4 signature)", source)
        self.assertIn("return !srMaterialIsReactive(previous) && !srMaterialIsReactive(current)", source)
        self.assertIn(">= 128.0", source)

    def test_foliage_and_snow_reactive_flag_survives_tessellation(self):
        vertex = self.read("program/Gbuffers/Terrain.vert")
        control = self.read("program/Gbuffers/Terrain.tcs")
        evaluation = self.read("program/Gbuffers/Terrain.tes")
        fragment = self.read("program/Gbuffers/Terrain.frag")
        self.assertIn("materialIDs < 6u) || materialIDs == 7u", vertex)
        self.assertIn("if (materialIDs == 10u) temporalReactive = 1u", vertex)
        self.assertIn("tc_temporalReactive[gl_InvocationID] = temporalReactive[i]", control)
        self.assertIn("temporalReactive = tc_temporalReactive[0]", evaluation)
        self.assertIn("materialIDs + (temporalReactive != 0u ? 128u : 0u)", fragment)

    def test_dynamic_nonterrain_surfaces_are_marked_reactive(self):
        expectations = {
            "program/Gbuffers/Water.frag": "uint reactiveBit = materialIDs == 17u ? 128u : 0u",
            "program/Gbuffers/Entities.frag": "mod(float(materialIDs), 128.0) + 128.1",
            "program/Gbuffers/Block.frag": "mod(float(materialIDs), 128.0) + 128.1",
            "program/Gbuffers/Particles.frag": "128.1 / 255.0",
            "program/Gbuffers/EntitiesTranslucent.frag": "254.1 / 255.0",
            "program/Gbuffers/ParticlesTranslucent.frag": "254.1 / 255.0",
        }
        for path, marker in expectations.items():
            with self.subTest(path=path):
                self.assertIn(marker, self.read(path))

    def test_all_temporal_reuse_stages_use_shared_material_validation(self):
        for path in (
            "program/Softraced_restir_a.comp",
            "program/Softraced_restir_gi.comp",
            "program/Softraced_filter.comp",
        ):
            with self.subTest(path=path):
                self.assertIn("srMaterialMatches(", self.read(path))


if __name__ == "__main__":
    unittest.main()
