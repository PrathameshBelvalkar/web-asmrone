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

// The Hentai catalogue the app ships with (app/src/main/assets/hanime). Run by hand; it reads the live sites.
tasks.register<JavaExec>("hanimeSeed") {
    group = "echo"
    description = "Downloads hanime's catalogue and hentaibros' post list into the app's bundled seed."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.echo.services.hanime.HanimeSeedToolKt")
    args(rootProject.file("app/src/main/assets/hanime").absolutePath)
}
