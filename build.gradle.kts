val ktorVersion: String by project
val qsKotlinVersion: String by project
val jsoupVersion: String by project
val kotlinLoggingVersion: String by project
val slf4jVersion: String by project

plugins {
  id("buildsrc.convention.kotlin-jvm")
  `java-library`
  id("com.github.ben-manes.versions") version "0.53.0"
  kotlin("plugin.serialization") version "2.3.0"
}

group = "com.backroomer"

version = "1.0.0"

dependencies {
  implementation("io.ktor:ktor-client-core:$ktorVersion")
  implementation("io.ktor:ktor-client-cio:$ktorVersion")
  implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
  implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
  implementation("io.github.techouse:qs-kotlin:$qsKotlinVersion")
  implementation("org.jsoup:jsoup:$jsoupVersion")
  implementation("io.github.oshai:kotlin-logging-jvm:$kotlinLoggingVersion")
  testImplementation("org.slf4j:slf4j-simple:$slf4jVersion")
}
