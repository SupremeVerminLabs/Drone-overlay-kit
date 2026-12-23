// Pure-Kotlin flight maths, KML reading and safety rules. No Android or DJI code, so it is unit-tested on any machine.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
}
