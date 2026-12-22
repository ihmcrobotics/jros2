# jros2 Examples

Each subdirectory is a standalone Gradle project. Inside a checkout of `jros2`, each project's `settings.gradle.kts` includes the root repository with `includeBuild("../..")`; remove that block to build against the published `us.ihmc:jros2:1.6.0` artifact from `https://robotlabfiles.ihmc.us/repository/`.

Run any example from its directory with `./gradlew run` (or `gradlew.bat run` on Windows).

| Example | What it demonstrates | Run |
|---|---|---|
| [ros2-talker-listener](ros2-talker-listener) | Minimal publisher and subscription on `/chatter` (`example_interfaces/msg/String`) reusing message objects | `cd examples/ros2-talker-listener && ./gradlew run` |
| [ros2-services](ros2-services) | ROS 2 service server and client (`example_interfaces/srv/AddTwoInts`) with sync and concurrent requests | `cd examples/ros2-services && ./gradlew run` (`--args="--server"` for `ros2 service call`) |
| [ros2-parameters](ros2-parameters) | Typed node parameters, descriptors, validation callbacks, atomic updates, `rcl_interfaces` remote access, and `/parameter_events` | `cd examples/ros2-parameters && ./gradlew run` (`--args="--server"` for `ros2 param`) |
| [ros2-actions](ros2-actions) | ROS 2 action server and client (`example_interfaces/action/Fibonacci`) with goal rejection, feedback streaming, and cancellation | `cd examples/ros2-actions && ./gradlew run` (`--args="--server"` for `ros2 action send_goal`) |
| [ros2-context-and-async](ros2-context-and-async) | `ROS2Context` shared participant, namespaces and relative/`~` topics, `ROS2CallbackExecutor`, `ROS2ThreadSettings`, `AsyncROS2Node`, allocation-free `SampleInfo`, and opt-in statistics | `cd examples/ros2-context-and-async && ./gradlew run` |
| [ros2-shared-memory](ros2-shared-memory) | Large `sensor_msgs/Image` transfer with `ROS2NodeOptions.shmSegmentSize(...)` (8 MiB) and SHM-only transport | `cd examples/ros2-shared-memory && ./gradlew run` |
| [custom-message-class](custom-message-class) | `us.ihmc.jros2.generator` plugin generating `.msg`, `.srv`, and `.action` classes with a custom `typeToClass` adapter (`MyPoint3DMessage`) | `cd examples/custom-message-class && ./gradlew generateMessages run` |
| [ros2-opencv-webcam](ros2-opencv-webcam) | Capturing webcam frames with JavaCV/OpenCV and publishing `sensor_msgs/Image` with `ROS2QoSProfile.SENSOR_DATA` | `cd examples/ros2-opencv-webcam && ./gradlew run` |
| [native-check](native-check) | Quick native library, ABI, DDS-Security, and loopback check used on constrained/emulated targets | `cd examples/native-check && ./gradlew run` (`--args="--expect-abi 3 --expect-security"`) |
