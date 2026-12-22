/*
 *  Copyright 2026 Florida Institute for Human and Machine Cognition (IHMC)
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

import sensor_msgs.JointState;
import us.ihmc.jros2.AsyncROS2Node;
import us.ihmc.jros2.AsyncROS2Publisher;
import us.ihmc.jros2.ROS2CallbackExecutor;
import us.ihmc.jros2.ROS2Context;
import us.ihmc.jros2.ROS2DiscoveryRange;
import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2NodeOptions;
import us.ihmc.jros2.ROS2QoSProfile;
import us.ihmc.jros2.ROS2Subscription;
import us.ihmc.jros2.ROS2ThreadSettings;
import us.ihmc.jros2.ROS2Topic;
import us.ihmc.jros2.SampleInfo;
import us.ihmc.jros2.Statistics;
import us.ihmc.jros2.Statistics.StatisticDataType;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Demonstrates jros2 1.6.0 runtime features for low-latency, allocation-free robotics loops:
 * <ul>
 *    <li>{@link ROS2Context}: multiple namespaced nodes sharing a single DDS participant</li>
 *    <li>{@link ROS2NodeOptions}: namespace, relative and private ({@code ~}) topic resolution, discovery range,
 *        and {@link ROS2ThreadSettings}</li>
 *    <li>{@link AsyncROS2Node} / {@link AsyncROS2Publisher}: non-blocking queued publishing</li>
 *    <li>{@link ROS2CallbackExecutor}: allocation-free callback worker thread</li>
 *    <li>Allocation-free {@code reader.read(message, sampleInfo)} and opt-in message statistics</li>
 * </ul>
 */
public class ContextAndAsyncExample
{
   public static void main(String[] args) throws InterruptedException
   {
      int sampleCount = 50;
      CountDownLatch done = new CountDownLatch(sampleCount);

      // Participant-level options belong to the shared ROS2Context (discovery range, thread settings, SHM size, etc.).
      ROS2ThreadSettings threadSettings = new ROS2ThreadSettings().stackSizeBytes(256 * 1024);
      ROS2NodeOptions contextOptions = ROS2NodeOptions.defaults()
                                                      .discoveryRange(ROS2DiscoveryRange.LOCALHOST)
                                                      .threadSettings(threadSettings);

      // Outer context loads natives and owns the shared DDS participant; inner resources close in reverse order:
      // telemetryNode & controllerNode stop callbacks first, callbackExecutor drains, then sampleInfo frees native memory.
      try (ROS2Context context = ROS2Context.create(contextOptions))
      {
         try (SampleInfo sampleInfo = new SampleInfo();
              ROS2CallbackExecutor callbackExecutor = new ROS2CallbackExecutor("robot-callbacks");
              AsyncROS2Node controllerNode = new AsyncROS2Node("controller",
                                                               ROS2NodeOptions.defaults().context(context).namespace("/robot"));
              ROS2Node telemetryNode = new ROS2Node("telemetry",
                                                    ROS2NodeOptions.defaults()
                                                                   .context(context)
                                                                   .namespace("/robot")
                                                                   .callbackExecutor(callbackExecutor)))
         {
            // Relative topic "joint_states" resolves to "/robot/joint_states"; private "~/status" resolves to "/robot/controller/status".
            ROS2Topic<JointState> jointStatesTopic = new ROS2Topic<>("joint_states", JointState.class, ROS2QoSProfile.DEFAULT);
            ROS2Topic<std_msgs.String_> statusTopic = new ROS2Topic<>("~/status", std_msgs.String_.class);
            System.out.println("Resolved joint topic:  " + controllerNode.resolveTopicName(jointStatesTopic.getName()));
            System.out.println("Resolved status topic: " + controllerNode.resolveTopicName(statusTopic.getName()));

            // Preallocated receive objects so steady-state callbacks allocate nothing on the Java heap.
            JointState receivedState = new JointState();
            ROS2Subscription<JointState> subscription = telemetryNode.createSubscription(jointStatesTopic, reader ->
            {
               if (reader.read(receivedState, sampleInfo))
               {
                  long latencyMicros = (sampleInfo.getReceptionTimestampNanos() - sampleInfo.getSourceTimestampNanos()) / 1_000L;
                  if (done.getCount() == sampleCount || done.getCount() == 1)
                  {
                     System.out.printf("Callback on [%s]: joint=%s pos=%.3f rad (source->recv=%d us)%n",
                                       Thread.currentThread().getName(),
                                       receivedState.getName().get(0),
                                       receivedState.getPosition().get(0),
                                       latencyMicros);
                  }
                  done.countDown();
               }
            });
            // Message statistics are opt-in so hot paths stay lean by default.
            subscription.setStatisticsEnabled(true);

            AsyncROS2Publisher<JointState> publisher = controllerNode.createPublisher(jointStatesTopic);
            publisher.setStatisticsEnabled(true);

            if (!publisher.waitForSubscription(5000) || !subscription.waitForPublisher(5000))
            {
               throw new IllegalStateException("Publisher and subscription did not match within 5 s");
            }

            // Preallocate one JointState and mutate it in place each tick.
            JointState state = new JointState();
            state.getHeader().setFrameId("base_link");
            state.getName().add("shoulder_pitch");
            state.getPosition().add(0.0);
            state.getVelocity().add(0.0);

            for (int i = 0; i < sampleCount; i++)
            {
               long nowNanos = System.nanoTime();
               state.getHeader().getStamp().setSec((int) (nowNanos / 1_000_000_000L));
               state.getHeader().getStamp().setNanosec((int) (nowNanos % 1_000_000_000L));
               state.getPosition().putAt(0, Math.sin(i * 0.1));
               state.getVelocity().putAt(0, Math.cos(i * 0.1));

               // Non-blocking offer() returns false instead of blocking if the queue is full.
               publisher.offer(state);
               LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }

            if (!done.await(5, TimeUnit.SECONDS))
            {
               throw new IllegalStateException("Expected " + sampleCount + " samples, still waiting on " + done.getCount());
            }

            // Read statistics into reusable Statistics holders without allocating.
            Statistics periodStats = new Statistics();
            Statistics sizeStats = new Statistics();
            subscription.readMessagePeriodStatistics(periodStats);
            subscription.readMessageSizeStatistics(sizeStats);

            System.out.printf("Published %d samples (dropped=%d), avg period=%.2f ms, avg size=%.0f bytes%n",
                              sampleCount,
                              publisher.getDroppedMessageCount(),
                              periodStats.get(StatisticDataType.AVERAGE),
                              sizeStats.get(StatisticDataType.AVERAGE));
         }
      }
   }
}
