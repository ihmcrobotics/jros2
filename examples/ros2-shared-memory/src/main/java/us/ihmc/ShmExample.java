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

import sensor_msgs.Image;
import us.ihmc.fastddsjava.profiles.TransportDescriptorTypeTools;
import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2NodeOptions;
import us.ihmc.jros2.ROS2Publisher;
import us.ihmc.jros2.ROS2QoSProfile;
import us.ihmc.jros2.ROS2Topic;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates shared-memory transport configuration in jros2:
 * <ol>
 *    <li>Large messages (1 MB camera images) with {@link ROS2NodeOptions#shmSegmentSize(long)} so fragments fit
 *        without Fast-DDS's 512 KiB repair delay (jros2 defaults to 4 MiB; here we configure 8 MiB explicitly).</li>
 *    <li>Restricting a node to Shared Memory transport only via {@link ROS2NodeOptions#transports}.</li>
 * </ol>
 */
public class ShmExample
{
   public static void main(String[] args) throws InterruptedException
   {
      // 1. Large image transfer over shared memory with an explicit 8 MiB segment (default in jros2 is 4 MiB).
      ROS2Topic<Image> imageTopic = new ROS2Topic<>("/shm_example/image", Image.class, ROS2QoSProfile.SENSOR_DATA);
      int frameCount = 5;
      CountDownLatch framesReceived = new CountDownLatch(frameCount);

      ROS2NodeOptions largeShmOptions = ROS2NodeOptions.defaults().shmSegmentSize(8L << 20);
      try (ROS2Node publisherNode = new ROS2Node("shm_image_publisher", largeShmOptions);
           ROS2Node subscriberNode = new ROS2Node("shm_image_subscriber", largeShmOptions))
      {
         Image receivedImage = new Image();
         var subscription = subscriberNode.createSubscription(imageTopic, reader ->
         {
            if (reader.read(receivedImage))
            {
               System.out.printf("Received %dx%d %s image (%d bytes) over SHM%n",
                                 receivedImage.getWidth(),
                                 receivedImage.getHeight(),
                                 receivedImage.getEncoding(),
                                 receivedImage.getData().size());
               framesReceived.countDown();
            }
         });

         ROS2Publisher<Image> publisher = publisherNode.createPublisher(imageTopic);
         // Wait for both sides to match before publishing BEST_EFFORT samples.
         if (!publisher.waitForSubscription(5000) || !subscription.waitForPublisher(5000))
         {
            throw new IllegalStateException("Image publisher and subscription did not match within 5 s");
         }

         Image image = new Image();
         image.setWidth(640);
         image.setHeight(512);
         image.setStep(640 * 3);
         image.setEncoding("rgb8");
         byte[] pixels = new byte[640 * 512 * 3];
         for (int i = 0; i < pixels.length; i++)
         {
            pixels[i] = (byte) (i & 0xFF);
         }
         image.getData().addAll(pixels);

         for (int i = 0; i < frameCount; i++)
         {
            publisher.publish(image);
            Thread.sleep(50);
         }

         if (!framesReceived.await(5, TimeUnit.SECONDS))
         {
            throw new IllegalStateException("Expected " + frameCount + " SHM images, still waiting on " + framesReceived.getCount());
         }
      }

      // 2. SHM-only participant (no UDPv4 sockets opened; communicates only with processes on the same host).
      ROS2Topic<example_interfaces.Empty> pingTopic = new ROS2Topic<>("/shm_example/ping", example_interfaces.Empty.class);
      CountDownLatch pingReceived = new CountDownLatch(1);
      ROS2NodeOptions shmOnlyOptions = ROS2NodeOptions.defaults().transports(TransportDescriptorTypeTools.createSHMDescriptor());

      try (ROS2Node shmOnlyNode = new ROS2Node("shm_only_node", shmOnlyOptions))
      {
         var pingSubscription = shmOnlyNode.createSubscription(pingTopic, reader ->
         {
            if (reader.read() != null)
            {
               System.out.println("Received message on SHM-only node");
               pingReceived.countDown();
            }
         });

         ROS2Publisher<example_interfaces.Empty> publisher = shmOnlyNode.createPublisher(pingTopic);
         if (!publisher.waitForSubscription(5000) || !pingSubscription.waitForPublisher(5000))
         {
            throw new IllegalStateException("SHM-only publisher and subscription did not match within 5 s");
         }

         publisher.publish(new example_interfaces.Empty());
         if (!pingReceived.await(5, TimeUnit.SECONDS))
         {
            throw new IllegalStateException("Did not receive SHM-only message within 5 s");
         }
      }
   }
}
