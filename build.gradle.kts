plugins {
    // AGP 9 compiles Kotlin itself. The Kotlin plugin is only listed (not applied) to pin the
    // compiler version: it must be at least as new as the Kotlin that GeckoView was built with.
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}
