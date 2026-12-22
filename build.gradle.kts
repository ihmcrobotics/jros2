/*
 *  Copyright 2025 Florida Institute for Human and Machine Cognition (IHMC)
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
import us.ihmc.jros2.generator.jros2GenTask

plugins {
   id("java-library")
   id("java-gradle-plugin")
   id("us.ihmc.ihmc-build")

   id("us.ihmc.jros2.generator") version "1.5.1"
}

ihmc {
   group = "us.ihmc"
   version = project.property("version").toString()
   vcsUrl = "https://github.com/ihmcrobotics/jros2"
   openSource = true

   configureDependencyResolution()
   configurePublications()
}

ihmc.sourceSetProject("generator").plugins.apply("java-gradle-plugin")
ihmc.sourceSetProject("generator").gradlePlugin {
   website.set("https://github.com/ihmcrobotics/jros2")
   vcsUrl.set("https://github.com/ihmcrobotics/jros2")

   plugins {
      create("jros2Generator") {
         id = "us.ihmc.jros2.generator"
         displayName = "jros2 Interface Generator"
         description = "Gradle plugin to generate Java ROS 2 interface classes from .msg, .srv and .action files"
         tags.set(listOf("jros2", "ros2"))
         implementationClass = "us.ihmc.jros2.generator.jros2GeneratorPlugin"
      }
   }
}

java {
   sourceCompatibility = JavaVersion.VERSION_17
   targetCompatibility = JavaVersion.VERSION_17
}

// Avoid windows-1252 compile failures for UTF-8 test sources (e.g. wide-string literals).
tasks.withType<JavaCompile>().configureEach {
   options.encoding = "UTF-8"
}

tasks.javadoc {
   exclude("us/ihmc/fastddsjava/**")
}

sourceSets {
   named("main") {
      java.srcDirs("src/main/java-interfaces")
   }
}

mainDependencies {
}

parserDependencies {
}

generatorDependencies {
   api(gradleApi())

   api(ihmc.sourceSetProject("parser"))

   api("org.antlr:ST4:4.3.4") {
      isTransitive = true
   }
}

testDependencies {
   api(ihmc.sourceSetProject("parser"))
   api(ihmc.sourceSetProject("generator"))
}

// Steady-state allocation tests (tagged "allocation"): excluded from the regular test task and run by
// :jros2-test:allocationTest with escape analysis disabled and JaCoCo disabled.
ihmc.sourceSetProject("test").tasks.named<Test>("test") {
   useJUnitPlatform {
      excludeTags("allocation")
   }
   // Gradle's ProjectBuilder (jros2GenTaskTest runs the generator task in a test project) defines classes in java.lang
   jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
}

ihmc.sourceSetProject("test").tasks.register<Test>("allocationTest") {
   description = "Runs the steady-state allocation tests (tag 'allocation') with escape analysis disabled"
   group = "verification"
   val defaultTest = ihmc.sourceSetProject("test").tasks.named<Test>("test").get()
   testClassesDirs = defaultTest.testClassesDirs
   classpath = defaultTest.classpath
   useJUnitPlatform {
      includeTags("allocation")
   }
   maxParallelForks = 1
   // Disable escape analysis and C2 Tier 3/4 recompilation so HotSpot neither elides real Java allocations nor
   // attributes one-time Tier 3/4 compilation bookkeeping (48-248 bytes) to the measured thread. EpsilonGcAllocationTest
   // spawns a separate child JVM with default C2 settings.
   jvmArgs("-XX:-DoEscapeAnalysis", "-XX:TieredStopAtLevel=1")
}

// Code coverage (JaCoCo). The test task of the test project records execution data (src/test/build/jacoco/test.exec);
// tests that start child JVMs pass the agent on (fastddsjavaTestTools.coverageAgentArguments), so their code is recorded
// too. :jros2-test:jacocoTestReport writes XML and HTML to src/test/build/reports/jacoco/ and covers exactly the classes the
// tests load: the main classes of this project (us.ihmc.jros2, us.ihmc.fastddsjava and the bundled interfaces of
// src/main/java-interfaces) and the classes of the parser and generator source sets. Neither task runs the tests: run
// :jros2-test:test first (CI runs both with -x :jros2-test:test after its test step).
// The allocation test task runs without the JaCoCo agent: it would rewrite classes and allocate in them.
val jros2CoverageSourceSets = listOf(project, ihmc.sourceSetProject("parser"), ihmc.sourceSetProject("generator")).map {
   it.extensions.getByType<SourceSetContainer>().named("main")
}
// Generated code that the coverage thresholds leave out: the bundled interfaces (one package per ROS 2 package) and the
// classes generated from the Fast-DDS XML schema.
val jros2CoverageGeneratedClasses = (projectDir.resolve("src/main/java-interfaces").listFiles() ?: emptyArray())
   .filter { it.isDirectory }
   .map { "${it.name}/**" } + "us/ihmc/fastddsjava/profiles/gen/**"

ihmc.sourceSetProject("test").plugins.apply("jacoco")
ihmc.sourceSetProject("test").tasks.named<Test>("allocationTest") {
   extensions.configure<JacocoTaskExtension> {
      isEnabled = false
   }
}
ihmc.sourceSetProject("test").tasks.named<JacocoReport>("jacocoTestReport") {
   description = "Generates the JaCoCo coverage report (XML and HTML) of the test task"
   mustRunAfter(ihmc.sourceSetProject("test").tasks.named("test"))
   sourceDirectories.setFrom(jros2CoverageSourceSets.map { sourceSet -> sourceSet.map { it.allJava.srcDirs } })
   classDirectories.setFrom(jros2CoverageSourceSets.map { sourceSet -> sourceSet.map { it.output.classesDirs } })
   reports {
      xml.required = true
      html.required = true
      csv.required = false
   }
}
// Thresholds for the hand-written code. Platforms without the ROS 2 CLI or with ABI v1 natives (macOS, Windows) cover
// less and are not meant to be checked.
ihmc.sourceSetProject("test").tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
   description = "Verifies the JaCoCo coverage of the hand-written code (generated interfaces and XML schema classes excluded)"
   mustRunAfter(ihmc.sourceSetProject("test").tasks.named("test"))
   sourceDirectories.setFrom(jros2CoverageSourceSets.map { sourceSet -> sourceSet.map { it.allJava.srcDirs } })
   classDirectories.setFrom(jros2CoverageSourceSets.map { sourceSet ->
      sourceSet.map { it.output.classesDirs.asFileTree.matching { exclude(jros2CoverageGeneratedClasses) } }
   })
   violationRules {
      rule {
         limit {
            counter = "LINE"
            minimum = "0.88".toBigDecimal()
         }
         limit {
            counter = "BRANCH"
            minimum = "0.80".toBigDecimal()
         }
      }
   }
}

tasks.register("publishGenerator") {
   dependsOn(ihmc.sourceSetProject("parser").tasks["publish"])
   dependsOn(ihmc.sourceSetProject("generator").tasks["publish"])
}

// ROS 2 packages whose messages are bundled with jros2 (src/main/java-interfaces)
val jros2DefaultInterfacePackagePaths = listOf(
    projectDir.resolve("ros2_interfaces").resolve("example_interfaces").absolutePath,

    // rcl_interfaces used as dependency to common_interfaces; we include it here
    projectDir.resolve("ros2_interfaces").resolve("unique_identifier_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("action_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("builtin_interfaces").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("lifecycle_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("rcl_interfaces").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("rosgraph_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("rcl_interfaces").resolve("statistics_msgs").absolutePath,

    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("actionlib_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("diagnostic_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("geometry_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("nav_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("sensor_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("shape_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("std_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("std_srvs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("stereo_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("trajectory_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("common_interfaces").resolve("visualization_msgs").absolutePath,
    projectDir.resolve("ros2_interfaces").resolve("geometry2").resolve("tf2_msgs").absolutePath,

    projectDir.resolve("ros2_interfaces").resolve("jros2_example_interfaces").absolutePath,
)

// Generates with the published generator plugin (see the plugins block for its version)
tasks.register<jros2GenTask>("jros2GenerateDefaultInterfaces") {
    description = "Generate ROS 2 default interfaces source files with the published generator plugin. Until a plugin newer than 1.5.1 is " +
                  "published this drops the type hashes and CDR fixes of the bundled classes; use jros2GenerateDefaultInterfacesLocal instead"
    group = Char.MIN_VALUE + "jros2" // Hack to prevent Gradle from capitalizing jros2
    packagePaths = jros2DefaultInterfacePackagePaths
    outputDir = sourceSets["main"].java.srcDirs.find { it.name == "java-interfaces" }.toString()

    doFirst {
        // Make sure the git submodules are updated
        ProcessBuilder("git", "submodule", "update", "--init", "--recursive").directory(projectDir).inheritIO().start().waitFor()
    }
}

// Generates with the generator and parser sources of this repository (src/generator, src/parser) instead of the
// published plugin, and refreshes the bundled definitions resource that the generator uses to compute the type hashes
// of user messages that reference the bundled types.
val jros2GeneratorLocalClasspath: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies {
    jros2GeneratorLocalClasspath(project(ihmc.sourceSetProject("generator").path))
}

tasks.register<JavaExec>("jros2GenerateDefaultInterfacesLocal") {
    description = "Generate ROS 2 default interfaces source files with the generator sources of this repository"
    group = Char.MIN_VALUE + "jros2" // Hack to prevent Gradle from capitalizing jros2

    classpath = jros2GeneratorLocalClasspath
    mainClass.set("us.ihmc.jros2.generator.jros2GeneratorMain")

    val generatorArgs = mutableListOf(
        "--output-dir", projectDir.resolve("src").resolve("main").resolve("java-interfaces").absolutePath,
        "--bundled-definitions-output", projectDir.resolve("src").resolve("generator").resolve("resources").resolve("jros2_bundled_interfaces.txt").absolutePath,
        "--no-bundled-definitions",
    )
    jros2DefaultInterfacePackagePaths.forEach { generatorArgs.addAll(listOf("--package", it)) }
    args = generatorArgs

    doFirst {
        // Make sure the git submodules are checked out (they pin the humble branch of the interface repositories)
        ProcessBuilder("git", "submodule", "update", "--init", "--recursive").directory(projectDir).inheritIO().start().waitFor()
    }
}

// Copy runtime dependencies for Docker integration tests.
// Always create docker-libs/ even when runtimeClasspath is empty (no third-party jars),
// so the Docker image COPY step does not fail on a missing directory/glob.
tasks.register<Sync>("copyDockerDependencies") {
   description = "Copy runtime dependencies for Docker integration tests"
   group = "build"

   from(configurations.runtimeClasspath) {
      include("*.jar")
   }
   into(layout.buildDirectory.dir("docker-libs"))
   doLast {
      destinationDir.mkdirs()
   }
}

// Docker integration test for interface whitelisting (Linux only)
tasks.register<Exec>("testInterfaceWhitelistDocker") {
   description = "Run Docker-based integration tests for interface whitelisting (Linux only)"
   group = "verification"

   val isLinux = System.getProperty("os.name").lowercase().contains("linux")

   // Only run on Linux
   onlyIf {
      if (!isLinux) {
         println("INFO: Docker interface whitelist tests only run on Linux. Skipping on ${System.getProperty("os.name")}.")
      }
      isLinux
   }

   workingDir = projectDir
   commandLine = listOf("bash", "src/test/docker/test-interface-whitelist.sh")

   // Make test script executable
   doFirst {
      val testScript = projectDir.resolve("src/test/docker/test-interface-whitelist.sh")
      if (testScript.exists()) {
         testScript.setExecutable(true)
      }
   }

   // Show output
   standardOutput = System.out
   errorOutput = System.err
}
