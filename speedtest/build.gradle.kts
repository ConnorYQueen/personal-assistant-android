// Google's model library is made for a newer Java than this Android plugin's own packager reads.
buildscript { repositories { google(); mavenCentral() }; dependencies { classpath("com.android.tools:r8:9.6.3") } }
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.3.0" apply false
}
