package app.echo.android

import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/**
 * The device tests' runner: pins the fake catalogue (`echo.catalog=fake`) before the app starts, so the tests never
 * reach the sites whatever S.11 stored. Instrumentation.onCreate runs before Application.onCreate builds the container.
 */
class EchoTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        System.setProperty("echo.catalog", "fake")
        super.onCreate(arguments)
    }
}
