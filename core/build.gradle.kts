// Pure JVM logic shared by :app and :server. Versions are pinned to ones built for Kotlin 2.0.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    `java-test-fixtures` // the benchmarks' task list (src/testFixtures), shared by :server's and :app's
}

kotlin { jvmToolchain(17) }

dependencies {
    // Entity annotations only; :app's Room compiler reads them, :server ignores them.
    compileOnly("androidx.room:room-common:2.8.5")
    api("org.dmfs:lib-recur:0.17.1")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    // Notes' Markdown, parsed the same on the phone and the web (NoteMarkdown).
    api("org.commonmark:commonmark:0.33.0")
    api("org.commonmark:commonmark-ext-autolink:0.33.0")

    testImplementation("junit:junit:4.13.2")
}
