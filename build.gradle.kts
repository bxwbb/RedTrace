plugins {
    id("java")
    antlr
    application
    id("com.github.johnrengelman.shadow") version "8.1.1"
}

group = "io.github.bxwbb"
version = "1.0.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    // 离线环境也能使用已经安装在用户目录中的 JUnit 依赖，没有时再访问 Maven Central。
    mavenLocal()
    mavenCentral()
}

dependencies {
    antlr("org.antlr:antlr4:4.13.2")
    implementation("org.antlr:antlr4-runtime:4.13.2")
    implementation("org.jline:jline:3.30.4")

    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
}

tasks.generateGrammarSource {
    arguments = listOf(
        "-visitor",
        "-no-listener",
        "-package", "io.github.bxwbb.antlr"
    )
}

application {
    mainClass = "io.github.bxwbb.cli.ConsoleMain"
    // Windows 上 JDK 18+ 的 stdout 默认跟随系统代码页（GBK/936），显式钉成 UTF-8，否则中文输出乱码
    applicationDefaultJvmArgs = listOf("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

tasks.register<JavaExec>("runBatch") {
    group = "application"
    description = "运行原来的非交互批处理 .mcfunction 执行器"
    mainClass = "io.github.bxwbb.cli.BatchMain"
    classpath = sourceSets["main"].runtimeClasspath
}

tasks.shadowJar {
    archiveClassifier.set("cli-all")
    manifest {
        attributes["Main-Class"] = "io.github.bxwbb.cli.ConsoleMain"
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
