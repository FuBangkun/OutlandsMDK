plugins {
    id("com.fubangkun.outlandsgradle") version "{{ plugin_version }}"
}

repositories {
    flatDir {
        dirs("libs") // /libs
    }
    maven {
        name = "OutlandsMdk"
        url = uri(rootDir.resolve("gradle/repo"))
    }
    maven {
        name = "CurseMaven"
        url = uri("https://cursemaven.com")
        content {
            includeGroup("curse.maven")
        }
    }
    maven {
        name = "Modrinth"
        url = uri("https://api.modrinth.com/maven")
        content {
            includeGroup("maven.modrinth")
        }
    }
    mavenCentral()
    mavenLocal() // Must be last for caching to work
}

dependencies {
    modImplementation("curse.maven:had-enough-items-557549:9641480")
}
