package app.echo.core.translation

import app.echo.core.http.EchoHttp
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals

/** Against Google's gtx endpoint: ./gradlew :core:test -PliveTests (by hand, not in CI). */
@Tag("live")
class GtxLiveTest {
    @Test
    fun `translates over HTTP 1 1 (HTTP 2 gets a 429)`() = runBlocking {
        assertEquals("i like cats", GtxTranslator(EchoHttp.shared()).translate("猫が好き", Languages.ENGLISH).lowercase())
    }
}
