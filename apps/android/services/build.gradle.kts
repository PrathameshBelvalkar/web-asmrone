// :services. AsmrService, MangaService, JavService, JavStreamService, HanimeService and SourceRouter.
plugins {
    id("echo.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core"))
    listOf(
        "asmrone", "hasmr", "jasmr", "jnet", "threehentai", "javdatabase", "javguru", "hanime", "hentaibros",
    ).forEach {
        api(project(":source-$it"))
    }

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.okhttp.mockwebserver)
}
