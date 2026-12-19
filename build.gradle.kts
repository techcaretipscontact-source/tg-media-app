plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // Phase 2: Room's annotation processor. Version is "<kotlin version>-<ksp version>" -
    // confirmed against Maven Central's metadata for Kotlin 2.0.21, not guessed.
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
}
