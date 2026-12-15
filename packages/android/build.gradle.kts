plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

allprojects {
    group = providers.gradleProperty("GROUP").get()
    version = providers.gradleProperty("VERSION_NAME").get()
}

// Robolectric downloads its android-all jars at test time, outside Gradle's retries and cache.
// Resolve them through Gradle instead and run Robolectric offline against that directory.
val robolectricAndroidAll = listOf(
    "5.0.2_r3-robolectric-r0-i7", // SDK 21
    "14-robolectric-10818077-i7", // SDK 34
    "15-robolectric-12650502-i7", // SDK 35
)
subprojects {
    pluginManager.withPlugin("com.android.base") {
        // One configuration per version: a shared one would resolve to the newest only.
        val androidAll = robolectricAndroidAll.mapIndexed { i, version ->
            configurations.create("robolectricAndroidAll$i") { isTransitive = false }.also {
                dependencies.add(it.name, "org.robolectric:android-all-instrumented:$version")
            }
        }
        val jarsDir = layout.buildDirectory.dir("robolectric-android-all")
        val syncAndroidAll = tasks.register<Sync>("syncRobolectricAndroidAll") {
            from(androidAll)
            into(jarsDir)
        }
        tasks.withType<Test>().configureEach {
            dependsOn(syncAndroidAll)
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", jarsDir.get().asFile.absolutePath)
        }
    }
}

// Shared Maven publishing setup. Each published module declares its own
// publication; this block fills in POM metadata, repositories and signing.
subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    url.set(providers.gradleProperty("POM_URL"))
                    licenses {
                        license {
                            name.set(providers.gradleProperty("POM_LICENSE_NAME"))
                            url.set(providers.gradleProperty("POM_LICENSE_URL"))
                        }
                    }
                    developers {
                        developer {
                            id.set("anti-skydive")
                            name.set("anti-skydive contributors")
                        }
                    }
                    scm {
                        url.set(providers.gradleProperty("POM_SCM_URL"))
                    }
                }
            }
            repositories {
                maven {
                    name = "local"
                    url = uri(rootProject.layout.buildDirectory.dir("repo"))
                }
                val releasesUrl = providers.gradleProperty("mavenReleasesUrl").orNull
                if (releasesUrl != null) {
                    maven {
                        name = "remote"
                        url = uri(releasesUrl)
                        credentials {
                            username = providers.gradleProperty("mavenUsername").orNull
                            password = providers.gradleProperty("mavenPassword").orNull
                        }
                    }
                }
            }
        }
    }
    plugins.withId("signing") {
        val signingKey = providers.gradleProperty("signingInMemoryKey").orNull
        if (signingKey != null) {
            extensions.configure<SigningExtension> {
                useInMemoryPgpKeys(signingKey, providers.gradleProperty("signingInMemoryKeyPassword").orNull)
                sign(extensions.getByType<PublishingExtension>().publications)
            }
        }
    }
}
