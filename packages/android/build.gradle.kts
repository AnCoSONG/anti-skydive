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
