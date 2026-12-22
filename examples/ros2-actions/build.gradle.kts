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
   // ./gradlew run                      (self-contained server + client demo)
   // ./gradlew run --args="--server"    (keep action server running for ros2 action send_goal)
   mainClass.set("us.ihmc.ActionsExample")
}
