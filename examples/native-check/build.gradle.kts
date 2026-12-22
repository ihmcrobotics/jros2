plugins {
   id("java")
   id("application")
}

group = "us.ihmc"
version = "1.0.0"

repositories {
   mavenLocal()
   mavenCentral()
   maven {
      url = uri("https://robotlabfiles.ihmc.us/repository/")
      content {
         includeGroup("us.ihmc")
      }
   }
}

dependencies {
   implementation("us.ihmc:jros2:1.6.0")
}

application {
   // ./gradlew run [--args="--expect-security"]
   mainClass.set("us.ihmc.NativeCheck")
}
