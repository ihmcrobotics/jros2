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
package us.ihmc;

import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2Publisher;
import us.ihmc.jros2.ROS2Topic;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/*
 * A basic talker and listener example.
 * See: https://docs.ros.org/en/humble/Tutorials/Beginner-Client-Libraries/Writing-A-Simple-Cpp-Publisher-And-Subscriber.html
 */
public class TalkerListener
{
   public static void main(java.lang.String[] args) throws InterruptedException
   {
      /*
       * Create a topic with type example_interfaces/String.
       * Without an explicit ROS2QoSProfile the publisher and subscription use ROS2QoSProfile.DEFAULT, which matches ROS 2's
       * default profile (RELIABLE, VOLATILE, KEEP_LAST 10), so they also talk to rclcpp/rclpy nodes with default QoS, e.g.
       * "ros2 topic echo /chatter example_interfaces/msg/String".
       */
      ROS2Topic<example_interfaces.String_> topic = new ROS2Topic<>("/chatter", example_interfaces.String_.class);

      // Uses ROS_DOMAIN_ID if set (default 0). Make sure to .close() nodes when done.
      ROS2Node subscriptionNode = new ROS2Node("minimal_subscriber");
      ROS2Node publisherNode = new ROS2Node("minimal_publisher");

      Runtime.getRuntime().addShutdownHook(new Thread(() ->
      {
         publisherNode.close();
         subscriptionNode.close();
      }, "TalkerListenerShutdown"));

      // Reuse one message instance on the receive path to stay allocation-free.
      example_interfaces.String_ received = new example_interfaces.String_();
      subscriptionNode.createSubscription(topic, reader ->
      {
         if (reader.read(received))
         {
            System.out.printf("I heard: '%s'%n", received.getData());
         }
      });

      ROS2Publisher<example_interfaces.String_> publisher = publisherNode.createPublisher(topic);
      Thread publishThread = new Thread(new Runnable()
      {
         private final example_interfaces.String_ message = new example_interfaces.String_();
         private int count;

         @Override
         public void run()
         {
            while (!publisherNode.isClosed())
            {
               message.getData().setLength(0);
               message.getData().append("Hello world: ").append(count++);
               System.out.printf("Publishing: '%s'%n", message.getData());

               publisher.publish(message);

               LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(500));
            }
         }
      }, "PublishThread");

      publishThread.start();
      publishThread.join();
   }
}
