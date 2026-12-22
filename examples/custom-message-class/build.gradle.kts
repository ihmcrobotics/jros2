import us.ihmc.jros2.generator.jros2GenTask

plugins {
   id("java")
   id("application")
   id("us.ihmc.jros2.generator") version "1.6.0"
}

group = "us.ihmc"
version = "1.0.0"

repositories {
   mavenLocal()
   mavenCentral()
   maven {
      url = uri("https://robotlabfiles.ihmc.us/repository/")
      content {
         includeGroupByRegex("us\\.ihmc.*")
      }
   }
}

dependencies {
   implementation("us.ihmc:jros2:1.6.0")
}

application {
   mainClass.set("us.ihmc.CustomMessageClassTest")
}

tasks.register<jros2GenTask>("generateMessages") {
   packagePaths = listOf(
      projectDir.resolve("my_interfaces").absolutePath
   )

   // Generated .msg, .srv, and .action classes go into src/main/java
   outputDir = sourceSets["main"].java.srcDirs.find { it.name == "java" }.toString()

   typeToClass = mapOf("my_interfaces/MyPoint3D" to "us.ihmc.MyPoint3DMessage")
}
