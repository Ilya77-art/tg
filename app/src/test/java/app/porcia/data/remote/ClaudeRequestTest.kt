package app.porcia.data.remote

import com.anthropic.core.jsonMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeRequestTest {

    private val mapper = jsonMapper()

    @Test
    fun foodRequestShape() {
        val params = ClaudeVision.foodParams("QUJD", "что на фото?")
        val body = mapper.readTree(mapper.writeValueAsString(params._body()))

        assertEquals("claude-opus-5-5", body["model"].asText())
        assertEquals(16000, body["max_tokens"].asInt())
        assertEquals("default", body["fallbacks"].asText())
        assertEquals("medium", body["output_config"]["effort"].asText())

        val format = body["output_config"]["format"]
        assertEquals("json_schema", format["type"].asText())
        val schema = format["schema"]
        assertEquals("object", schema["type"].asText())
        assertEquals(false, schema["additionalProperties"].asBoolean())
        assertTrue(schema["properties"]["items"]["items"]["required"].map { it.asText() }.contains("kcal"))

        val content = body["messages"][0]["content"]
        assertEquals("image", content[0]["type"].asText())
        assertEquals("base64", content[0]["source"]["type"].asText())
        assertEquals("image/jpeg", content[0]["source"]["media_type"].asText())
        assertEquals("QUJD", content[0]["source"]["data"].asText())
        assertEquals("text", content[1]["type"].asText())

        val betas = params._headers().values("anthropic-beta").joinToString(",")
        assertTrue(betas, betas.contains("server-side-fallback-2026-07-01"))
    }

    @Test
    fun bodyRequestSchema() {
        val params = ClaudeVision.bodyParams("QUJD", "оцени")
        val body = mapper.readTree(mapper.writeValueAsString(params._body()))
        val required = body["output_config"]["format"]["schema"]["required"].map { it.asText() }
        assertTrue(required.containsAll(listOf("body_fat_percent", "range_low", "range_high")))
    }
}
