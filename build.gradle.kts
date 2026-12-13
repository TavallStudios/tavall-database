import java.util.zip.ZipFile

plugins {
    base
}

group = "org.tavall"
version = providers.gradleProperty("tavallVersion").orElse("1.1.0").get()

val h2 = libs.h2
val hibernateOrm = libs.hibernate.orm
val jakartaPersistence = libs.jakarta.persistence
val jacksonDatabind = libs.jackson.databind
val jacksonBom = libs.jackson.bom
val jedis = libs.jedis
val junitJupiter = libs.junit.jupiter
val junitBom = libs.junit.bom
val junitPlatformLauncher = libs.junit.platform.launcher
val mongodbDriver = libs.mongodb.driver
val postgresql = libs.postgresql
val tavallLogging = libs.tavall.logging
val tavallFilesystemApi = libs.tavall.filesystem.api
val tavallFilesystem = libs.tavall.filesystem
val testcontainersBom = libs.testcontainers.bom
val testcontainersJunitJupiter = libs.testcontainers.junit.jupiter

subprojects {
    group = rootProject.group
    version = rootProject.version

    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion = JavaLanguageVersion.of(25)
        withSourcesJar()
        withJavadocJar()
    }

    repositories {
        mavenCentral()
        // Tavall internal artifact repository (same convention as settings pluginManagement): an explicit URL wins,
        // and the development host's internal repository is the default only where it exists.
        val tavallInternalRepository = providers.gradleProperty("TAVALL_INTERNAL_PRIVATE_REPOSITORY_URL")
            .orElse(providers.environmentVariable("TAVALL_INTERNAL_PRIVATE_REPOSITORY_URL"))
            .orNull
            ?.takeIf(String::isNotBlank)
            ?: "/srv/dev-storage/deps/private/snapshots".takeIf { file(it).isDirectory }
        if (tavallInternalRepository != null) {
            maven {
                name = "TavallInternalPrivate"
                url = if (tavallInternalRepository.contains("://")) uri(tavallInternalRepository) else uri(file(tavallInternalRepository))
                content { includeGroupByRegex("org\\.tavall(?:\\..*)?") }
            }
        }
        val githubToken = providers.environmentVariable("GITHUB_TOKEN").orNull
        if (!githubToken.isNullOrBlank()) {
            listOf(
                "tavall-cloud",
                "tavall-logging",
                "tavall-concurrency",
                "tavall-reflection",
                "tavall-di",
                "tavall-eventbus",
                "tavall-cache",
                "tavall-database",
                "tavall-registry",
                "tavall-scheduler",
            ).forEach { repository ->
                maven("https://maven.pkg.github.com/TavallStudios/$repository") {
                    name = "github${repository.replace("-", "")}"
                    credentials {
                        username = providers.environmentVariable("GITHUB_ACTOR").orElse("github").get()
                        password = githubToken
                    }
                }
            }
        }
    }

    dependencyLocking {
        lockAllConfigurations()
    }

    dependencies {
        "testImplementation"(platform(junitBom))
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    tasks.withType<Jar>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    val verifyJarContents = tasks.register("verifyJarContents") {
        dependsOn(tasks.named("jar"))
        val archive = tasks.named<Jar>("jar").flatMap { it.archiveFile }
        inputs.file(archive)
        doLast {
            val forbidden = listOf(
                "com/fasterxml/",
                "com/mongodb/",
                "org/hibernate/",
                "org/postgresql/",
                "redis/clients/",
            )
            ZipFile(archive.get().asFile).use { jar ->
                val embedded = jar.entries().asSequence().map { it.name }
                    .firstOrNull { entry -> forbidden.any(entry::startsWith) }
                check(embedded == null) { "Third-party class embedded in first-party JAR: $embedded" }
            }
        }
    }

    tasks.named("check") {
        dependsOn(verifyJarContents)
    }

    extensions.configure<PublishingExtension> {
        publications {
            create<MavenPublication>("mavenJava") {
                from(components["java"])
                artifactId = project.name
            }
        }
        repositories {
            // Exact-source publication target (Tavall CI staging repository); unset by default.
            val exactSourceRepository = providers.gradleProperty("tavallPublishRepository").orNull
            if (!exactSourceRepository.isNullOrBlank()) {
                maven {
                    name = "TavallExactSource"
                    url = uri(exactSourceRepository)
                }
            }
            val token = providers.environmentVariable("GITHUB_TOKEN")
            if (token.isPresent) {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/TavallStudios/tavall-database")
                    credentials {
                        username = providers.environmentVariable("GITHUB_ACTOR").orNull
                        password = token.get()
                    }
                }
            }
        }
    }
}

project(":tavall-database-core-contracts") {
    dependencies {
        "api"(tavallLogging)
    }
}

project(":tavall-database-postgres") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
        "api"(postgresql)
        "api"(jakartaPersistence)
        "compileOnly"(hibernateOrm)
        "runtimeOnly"(hibernateOrm)
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"("org.apiguardian:apiguardian-api:1.1.2")
        "testRuntimeOnly"(h2)
        "testRuntimeOnly"(junitPlatformLauncher)
        "testRuntimeOnly"("org.apiguardian:apiguardian-api:1.1.2")
    }
}

project(":tavall-database-mongo") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
        "api"(mongodbDriver)
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"(junitPlatformLauncher)
    }
}

project(":tavall-database-redis-api") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
    }

    // The public Redis API must stay client-free; a concrete client belongs only to the provider module.
    val verifyClientFreeApi = tasks.register("verifyClientFreeApi") {
        val compileClasspath = configurations.named("compileClasspath")
        inputs.files(compileClasspath)
        doLast {
            val leaked = compileClasspath.get().resolvedConfiguration.resolvedArtifacts
                .map { "${it.moduleVersion.id.group}:${it.name}" }
                .filter { it.startsWith("redis.clients") || it.startsWith("io.lettuce") || it.startsWith("org.redisson") }
            check(leaked.isEmpty()) { "tavall-database-redis-api must not expose a concrete Redis client: $leaked" }
        }
    }
    tasks.named("check") {
        dependsOn(verifyClientFreeApi)
    }
}

project(":tavall-database-redis") {
    dependencies {
        "api"(project(":tavall-database-redis-api"))
        "api"(jedis)
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"("org.apiguardian:apiguardian-api:1.1.2")
        "testRuntimeOnly"(junitPlatformLauncher)
    }
}

project(":tavall-database-qdrant") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
        "api"(platform(jacksonBom))
        "api"(jacksonDatabind)
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"(junitPlatformLauncher)
    }
}

project(":tavall-database-resilience-api") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
    }

    // Outage-resistance contracts stay provider-free: no database client or filesystem implementation.
    val verifyProviderFreeApi = tasks.register("verifyProviderFreeApi") {
        val compileClasspath = configurations.named("compileClasspath")
        inputs.files(compileClasspath)
        doLast {
            val leaked = compileClasspath.get().resolvedConfiguration.resolvedArtifacts
                .map { "${it.moduleVersion.id.group}:${it.name}" }
                .filter { coordinate ->
                    listOf("org.postgresql", "redis.clients", "org.mongodb", "org.hibernate", "org.tavall.filesystem")
                        .any(coordinate::startsWith)
                }
            check(leaked.isEmpty()) { "tavall-database-resilience-api must stay provider-free: $leaked" }
        }
    }
    tasks.named("check") {
        dependsOn(verifyProviderFreeApi)
    }
}

project(":tavall-database-resilience") {
    dependencies {
        "api"(project(":tavall-database-resilience-api"))
        "api"(tavallFilesystemApi)
        "implementation"(tavallFilesystem)
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"(junitPlatformLauncher)
        "testRuntimeOnly"("org.apiguardian:apiguardian-api:1.1.2")
    }
}

project(":tavall-database-core") {
    dependencies {
        "api"(project(":tavall-database-core-contracts"))
        "api"(project(":tavall-database-redis-api"))
        "api"(project(":tavall-database-postgres"))
        "api"(project(":tavall-database-mongo"))
        "api"(project(":tavall-database-redis"))
        "api"(project(":tavall-database-qdrant"))
    }
}

project(":tavall-database-test-suite") {
    dependencies {
        "api"(project(":tavall-database-core"))
        "api"(project(":tavall-database-redis-api"))
        "testImplementation"(platform(testcontainersBom))
        "testImplementation"(testcontainersJunitJupiter)
        "api"(project(":tavall-database-postgres"))
        "api"(project(":tavall-database-mongo"))
        "api"(project(":tavall-database-redis"))
        "api"(project(":tavall-database-qdrant"))
        "api"(project(":tavall-database-resilience"))
        "testImplementation"(junitJupiter)
        "testRuntimeOnly"(junitPlatformLauncher)
        "testRuntimeOnly"("org.apiguardian:apiguardian-api:1.1.2")
    }
}
