package art.faeartz.kittylauncher.owl

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GlslTextTest {
    @Test fun `Typen werden uebersetzt, aehnliche Namen bleiben`() {
        val g = GlslText.of("uniform float2 size; layout(color) uniform half4 ink; float3 float2x(int2 a); half4 main(float2 p) { half x = 1.0; float2x2 m; return half4(x); }")
        assertTrue(g.contains("uniform vec2 size;"))
        assertTrue(g.contains(" uniform vec4 ink;"))
        assertTrue(g.contains("vec3 float2x(ivec2 a)"))
        assertTrue(g.contains("vec4 agsl_main(vec2 p) { float x = 1.0; mat2 m; return vec4(x); }"))
        assertTrue(g.startsWith("#version 300 es\n"))
    }

    @Test fun `Bilder als Eingang werden abgelehnt`() {
        assertTrue(runCatching { GlslText.of("uniform shader img; half4 main(float2 p) { return img.eval(p); }") }.isFailure)
    }

    @Test fun `in den Szenen bleibt kein AGSL-Typ uebrig`() {
        val dir = File("src/main/assets/scenes")
        val common = File(dir, "common.agsl").readText()
        for (s in art.faeartz.kittylauncher.ui.Scene.entries) {
            val g = GlslText.of(common + File(dir, "${s.id}.agsl").readText())
            assertFalse(s.id, Regex("""\b(half|float[234]|half[234])\b""").containsMatchIn(g))
        }
    }

    @Test fun `die Pixelgroesse haelt das Bild klein`() {
        assertEquals(1, pixelScaleFor(400f, 400f))
        assertEquals(4, pixelScaleFor(1080f, 2340f))
    }
}
