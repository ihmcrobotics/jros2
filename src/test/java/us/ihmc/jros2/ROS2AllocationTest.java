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
package us.ihmc.jros2;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import us.ihmc.fastddsjava.cdr.CDRBuffer;
import us.ihmc.fastddsjava.cdr.idl.IDLBoolSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLByteSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLCharSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLDoubleSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLFloatSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLIntSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLLongSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLObjectSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLShortSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLStringSequence;
import us.ihmc.fastddsjava.cdr.idl.IDLWStringSequence;

import java.lang.management.ManagementFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.*;
import static us.ihmc.jros2.PubSubTestTools.*;

/**
 * Steady-state allocation tests for jros2's publish, subscribe, polling, async, callback executor, statistics, CDR,
 * sequence, and generated-message hot paths.
 * <p>
 * Uses HotSpot's {@link ThreadMXBean#getThreadAllocatedBytes(long)} directly under {@code -XX:-DoEscapeAnalysis}
 * (configured by {@code :jros2-test:allocationTest}): no bytecode-rewriting agent or internal JDK flags required.
 */
@Tag("allocation")
public class ROS2AllocationTest
{
   private static final ThreadMXBean THREAD_MX_BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();

   /** Prevents dead-code elimination of the sanity allocation in {@link #testAllocationProbeDetectsRealAllocation()}. */
   private static volatile Object sink;

   private static long currentThreadAllocatedBytes()
   {
      return THREAD_MX_BEAN.getCurrentThreadAllocatedBytes();
   }

   private static long threadAllocatedBytes(long threadId)
   {
      return THREAD_MX_BEAN.getThreadAllocatedBytes(threadId);
   }

   private static void assertZeroAllocation(String label, int warmup, int iterations, IntConsumer body)
   {
      assertTrue(THREAD_MX_BEAN.isThreadAllocatedMemorySupported(), "ThreadMXBean allocation tracking is required");
      if (!THREAD_MX_BEAN.isThreadAllocatedMemoryEnabled())
      {
         THREAD_MX_BEAN.setThreadAllocatedMemoryEnabled(true);
      }

      for (int i = 0; i < warmup; ++i)
      {
         body.accept(i);
      }

      // Allow up to 3 windows so a one-time HotSpot C2 constant-pool resolution cannot flake the measurement;
      // any repeating allocation still fails every window.
      long lastAllocated = -1;
      int base = warmup;
      for (int attempt = 0; attempt < 3; ++attempt)
      {
         long before = currentThreadAllocatedBytes();
         for (int i = 0; i < iterations; ++i)
         {
            body.accept(base + i);
         }
         lastAllocated = currentThreadAllocatedBytes() - before;
         if (lastAllocated == 0L)
         {
            return;
         }
         base += iterations;
      }

      assertEquals(0L, lastAllocated, label + ": allocated " + lastAllocated + " bytes across " + iterations + " steady-state iterations");
   }

   @Test
   public void testAllocationProbeDetectsRealAllocation()
   {
      long before = currentThreadAllocatedBytes();
      sink = new byte[128];
      long allocated = currentThreadAllocatedBytes() - before;
      assertTrue(allocated >= 128, "Expected ThreadMXBean to observe >= 128 bytes, got " + allocated);

      assertThrows(AssertionError.class, () -> assertZeroAllocation("injected", 10, 50, i ->
      {
         if (i % 25 == 0)
         {
            sink = new byte[32];
         }
      }));
   }

   @Test
   @Timeout(30)
   public void testCdrBufferAndSequencesZeroAllocation()
   {
      CDRBuffer buffer = new CDRBuffer();
      StringBuilder strSrc = new StringBuilder("joint_state_frame_utf8_€");
      StringBuilder strDst = new StringBuilder(64);
      StringBuilder wstrSrc = new StringBuilder("wide_€_😀");
      StringBuilder wstrDst = new StringBuilder(64);

      byte[] bytes = new byte[64];
      boolean[] bools = new boolean[16];
      char[] chars = new char[16];
      short[] shorts = new short[32];
      int[] ints = new int[32];
      long[] longs = new long[32];
      float[] floats = new float[32];
      double[] doubles = new double[32];

      IDLByteSequence byteSeqSrc = new IDLByteSequence(64);
      IDLByteSequence byteSeqDst = new IDLByteSequence(64);
      IDLBoolSequence boolSeqSrc = new IDLBoolSequence(16);
      IDLBoolSequence boolSeqDst = new IDLBoolSequence(16);
      IDLCharSequence charSeqSrc = new IDLCharSequence(16);
      IDLCharSequence charSeqDst = new IDLCharSequence(16);
      IDLShortSequence shortSeqSrc = new IDLShortSequence(32);
      IDLShortSequence shortSeqDst = new IDLShortSequence(32);
      IDLIntSequence intSeqSrc = new IDLIntSequence(32);
      IDLIntSequence intSeqDst = new IDLIntSequence(32);
      IDLLongSequence longSeqSrc = new IDLLongSequence(32);
      IDLLongSequence longSeqDst = new IDLLongSequence(32);
      IDLFloatSequence floatSeqSrc = new IDLFloatSequence(32);
      IDLFloatSequence floatSeqDst = new IDLFloatSequence(32);
      IDLDoubleSequence doubleSeqSrc = new IDLDoubleSequence(32);
      IDLDoubleSequence doubleSeqDst = new IDLDoubleSequence(32);
      IDLStringSequence strSeqSrc = new IDLStringSequence(8);
      IDLStringSequence strSeqDst = new IDLStringSequence(8);
      IDLWStringSequence wstrSeqSrc = new IDLWStringSequence(4);
      IDLWStringSequence wstrSeqDst = new IDLWStringSequence(4);
      IDLObjectSequence<geometry_msgs.Pose> objSeqSrc = new IDLObjectSequence<>(8, geometry_msgs.Pose.class);
      IDLObjectSequence<geometry_msgs.Pose> objSeqDst = new IDLObjectSequence<>(8, geometry_msgs.Pose.class);

      byteSeqSrc.addAll(bytes);
      boolSeqSrc.addAll(bools);
      charSeqSrc.addAll(chars);
      shortSeqSrc.addAll(shorts);
      intSeqSrc.addAll(ints);
      longSeqSrc.addAll(longs);
      floatSeqSrc.addAll(floats);
      doubleSeqSrc.addAll(doubles);
      strSeqSrc.add("alpha");
      strSeqSrc.add("beta_€");
      wstrSeqSrc.add("wide_€");
      for (int i = 0; i < 4; ++i)
      {
         objSeqSrc.add().getPosition().setX(i);
      }

      assertZeroAllocation("CDRBuffer + IDL sequences", 500, 1000, i ->
      {
         buffer.rewind();
         buffer.writePayloadHeader();
         buffer.writeByte((byte) i);
         buffer.writeBoolean((i & 1) == 0);
         buffer.writeChar((char) (i & 0x7F));
         buffer.writeShort((short) i);
         buffer.writeInt(i);
         buffer.writeLong(i);
         buffer.writeFloat(i * 0.5f);
         buffer.writeDouble(i * 0.25);
         buffer.writeString(strSrc);
         buffer.writeWString(wstrSrc);
         buffer.writeByteArray(bytes);
         buffer.writeBooleanArray(bools);
         buffer.writeCharArray(chars);
         buffer.writeShortArray(shorts);
         buffer.writeIntArray(ints);
         buffer.writeLongArray(longs);
         buffer.writeFloatArray(floats);
         buffer.writeDoubleArray(doubles);
         byteSeqSrc.serialize(buffer);
         boolSeqSrc.serialize(buffer);
         charSeqSrc.serialize(buffer);
         shortSeqSrc.serialize(buffer);
         intSeqSrc.serialize(buffer);
         longSeqSrc.serialize(buffer);
         floatSeqSrc.serialize(buffer);
         doubleSeqSrc.serialize(buffer);
         strSeqSrc.serialize(buffer);
         wstrSeqSrc.serialize(buffer);
         objSeqSrc.serialize(buffer);

         int written = buffer.getBufferUnsafe().position();
         buffer.beginRead(written);
         buffer.readPayloadHeader();
         buffer.readByte();
         buffer.readBoolean();
         buffer.readChar();
         buffer.readShort();
         buffer.readInt();
         buffer.readLong();
         buffer.readFloat();
         buffer.readDouble();
         buffer.readString(strDst);
         buffer.readWString(wstrDst);
         buffer.readByteArray(bytes);
         buffer.readBooleanArray(bools);
         buffer.readCharArray(chars);
         buffer.readShortArray(shorts);
         buffer.readIntArray(ints);
         buffer.readLongArray(longs);
         buffer.readFloatArray(floats);
         buffer.readDoubleArray(doubles);
         byteSeqDst.deserialize(buffer);
         boolSeqDst.deserialize(buffer);
         charSeqDst.deserialize(buffer);
         shortSeqDst.deserialize(buffer);
         intSeqDst.deserialize(buffer);
         longSeqDst.deserialize(buffer);
         floatSeqDst.deserialize(buffer);
         doubleSeqDst.deserialize(buffer);
         strSeqDst.deserialize(buffer);
         wstrSeqDst.deserialize(buffer);
         objSeqDst.deserialize(buffer);

         byteSeqDst.set(byteSeqSrc);
         boolSeqDst.set(boolSeqSrc);
         charSeqDst.set(charSeqSrc);
         shortSeqDst.set(shortSeqSrc);
         intSeqDst.set(intSeqSrc);
         longSeqDst.set(longSeqSrc);
         floatSeqDst.set(floatSeqSrc);
         doubleSeqDst.set(doubleSeqSrc);
         strSeqDst.set(strSeqSrc);
         wstrSeqDst.set(wstrSeqSrc);
         objSeqDst.set(objSeqSrc, geometry_msgs.Pose::set);
      });
   }

   @Test
   @Timeout(30)
   public void testGeneratedMessagesZeroAllocation()
   {
      CDRBuffer buffer = new CDRBuffer();

      geometry_msgs.PoseStamped poseSrc = new geometry_msgs.PoseStamped();
      geometry_msgs.PoseStamped poseDst = new geometry_msgs.PoseStamped();
      poseSrc.getHeader().setFrameId("base_link");
      poseSrc.getPose().getOrientation().setW(1.0);

      sensor_msgs.JointState jointsSrc = new sensor_msgs.JointState();
      sensor_msgs.JointState jointsDst = new sensor_msgs.JointState();
      jointsSrc.getHeader().setFrameId("robot");
      for (int j = 0; j < 30; ++j)
      {
         jointsSrc.getName().add("joint_" + j);
         jointsSrc.getPosition().add(j * 0.1);
         jointsSrc.getVelocity().add(-j * 0.1);
         jointsSrc.getEffort().add(j * 0.5);
      }

      geometry_msgs.PoseArray arraySrc = new geometry_msgs.PoseArray();
      geometry_msgs.PoseArray arrayDst = new geometry_msgs.PoseArray();
      arraySrc.getHeader().setFrameId("world");
      for (int p = 0; p < 10; ++p)
      {
         arraySrc.getPoses().add().getPosition().setX(p);
      }

      sensor_msgs.Image imageSrc = new sensor_msgs.Image();
      sensor_msgs.Image imageDst = new sensor_msgs.Image();
      imageSrc.getHeader().setFrameId("camera");
      imageSrc.setWidth(640);
      imageSrc.setHeight(512);
      imageSrc.setEncoding("rgb8");
      imageSrc.setStep(640 * 3);
      imageSrc.getData().ensureMinCapacity(640 * 512 * 3);
      imageSrc.getData().getBuffer().position(640 * 512 * 3);

      jros2_example_interfaces.TestMsg testMsgSrc = new jros2_example_interfaces.TestMsg();
      jros2_example_interfaces.TestMsg testMsgDst = new jros2_example_interfaces.TestMsg();
      testMsgSrc.setMyString("hello");
      testMsgSrc.getUnboundedIntegerArray().add(42);
      testMsgSrc.getUpToFiveUnboundedStrings().add("item");

      jros2_example_interfaces.StringTest stringTestSrc = new jros2_example_interfaces.StringTest();
      jros2_example_interfaces.StringTest stringTestDst = new jros2_example_interfaces.StringTest();
      stringTestSrc.setStr1("hello");
      stringTestSrc.setStr2("world");
      stringTestSrc.setStr3("wide");

      assertZeroAllocation("Generated messages CDR + set()", 200, 300, i ->
      {
         roundTripAndCopy(buffer, poseSrc, poseDst);
         roundTripAndCopy(buffer, jointsSrc, jointsDst);
         roundTripAndCopy(buffer, arraySrc, arrayDst);
         roundTripAndCopy(buffer, testMsgSrc, testMsgDst);
         roundTripAndCopy(buffer, stringTestSrc, stringTestDst);
      });

      assertZeroAllocation("1 MB Image CDR + set()", 20, 50, i -> roundTripAndCopy(buffer, imageSrc, imageDst));
   }

   private static <T extends ROS2Message<T>> void roundTripAndCopy(CDRBuffer buffer, T src, T dst)
   {
      int size = CDRBuffer.PAYLOAD_HEADER.length + src.calculateSizeBytes(0);
      buffer.rewind();
      buffer.ensureRemainingCapacity(size);
      buffer.writePayloadHeader();
      src.serialize(buffer);
      int written = buffer.getBufferUnsafe().position();
      buffer.beginRead(written);
      buffer.readPayloadHeader();
      dst.deserialize(buffer);
      dst.set(src);
   }

   @Test
   @Timeout(60)
   public void testSyncPublishAndInlineCallbackZeroAllocation()
   {
      ROS2Node node = new ROS2Node("alloc_sync_pubsub");
      try (SampleInfo info = new SampleInfo())
      {
         ROS2Topic<geometry_msgs.PoseStamped> topic = new ROS2Topic<>(uniqueTopicName("alloc_sync"), geometry_msgs.PoseStamped.class);
         geometry_msgs.PoseStamped incoming = new geometry_msgs.PoseStamped();
         AtomicInteger received = new AtomicInteger();
         AtomicLong callbackThreadId = new AtomicLong(-1);
         AtomicLong callbackAllocSnapshot = new AtomicLong(-1);

         ROS2Subscription<geometry_msgs.PoseStamped> subscription = node.createSubscription(topic, reader ->
         {
            if (reader.read(incoming, info))
            {
               callbackThreadId.compareAndSet(-1, Thread.currentThread().getId());
               callbackAllocSnapshot.set(currentThreadAllocatedBytes());
               received.incrementAndGet();
            }
         }, reliableKeepAll());
         ROS2Publisher<geometry_msgs.PoseStamped> publisher = node.createPublisher(topic, reliableKeepAll());
         awaitMatched(publisher, subscription);

         geometry_msgs.PoseStamped outgoing = new geometry_msgs.PoseStamped();
         outgoing.getHeader().setFrameId("base_link");

         int warmup = jros2.get().intraprocessDelivery() ? 15_000 : 5_000;
         int measured = 1000;
         for (int i = 0; i < warmup; ++i)
         {
            outgoing.getHeader().getStamp().setSec(i);
            outgoing.getPose().getPosition().setX(i);
            publisher.publish(outgoing);
            awaitCount(received, i + 1);
         }
         assertTrue(callbackThreadId.get() > 0, "callback never ran");

         long lastPubAlloc = -1;
         long lastCbAlloc = -1;
         int base = warmup;
         for (int attempt = 0; attempt < 3; ++attempt)
         {
            long pubBefore = currentThreadAllocatedBytes();
            long cbBefore = callbackAllocSnapshot.get();
            for (int i = 0; i < measured; ++i)
            {
               outgoing.getHeader().getStamp().setSec(base + i);
               outgoing.getPose().getPosition().setX(base + i);
               publisher.publish(outgoing);
               awaitCount(received, base + i + 1);
            }
            lastPubAlloc = currentThreadAllocatedBytes() - pubBefore;
            lastCbAlloc = callbackAllocSnapshot.get() - cbBefore;
            if (lastPubAlloc == 0L && lastCbAlloc == 0L)
            {
               return;
            }
            base += measured;
         }
         assertEquals(0L, lastPubAlloc, "ROS2Publisher.publish() allocated " + lastPubAlloc + " bytes across " + measured + " messages");
         assertEquals(0L, lastCbAlloc, "Inline subscription callback allocated " + lastCbAlloc + " bytes across " + measured + " messages");
      }
      finally
      {
         node.close();
      }
   }

   @Test
   @Timeout(60)
   public void testLargeImagePublishSubscribeZeroAllocation()
   {
      ROS2Node node = new ROS2Node("alloc_large_image");
      try
      {
         ROS2Topic<sensor_msgs.Image> topic = new ROS2Topic<>(uniqueTopicName("alloc_image"), sensor_msgs.Image.class);
         sensor_msgs.Image incoming = new sensor_msgs.Image();
         AtomicInteger received = new AtomicInteger();
         ROS2QoSProfile qos = new ROS2QoSProfile(ROS2QoSProfile.RELIABLE);
         qos.depth(4);

         ROS2Subscription<sensor_msgs.Image> subscription = node.createSubscription(topic, reader ->
         {
            if (reader.read(incoming))
            {
               received.incrementAndGet();
            }
         }, qos);
         ROS2Publisher<sensor_msgs.Image> publisher = node.createPublisher(topic, qos);
         awaitMatched(publisher, subscription);

         sensor_msgs.Image outgoing = new sensor_msgs.Image();
         outgoing.getHeader().setFrameId("camera");
         outgoing.setWidth(640);
         outgoing.setHeight(512);
         outgoing.setEncoding("rgb8");
         outgoing.setStep(640 * 3);
         outgoing.getData().ensureMinCapacity(640 * 512 * 3);
         outgoing.getData().getBuffer().position(640 * 512 * 3);

         assertZeroAllocation("1 MB Image publish()", 30, 50, i ->
         {
            outgoing.getHeader().getStamp().setSec(i);
            publisher.publish(outgoing);
            awaitCount(received, i + 1);
         });
      }
      finally
      {
         node.close();
      }
   }

   @Test
   @Timeout(60)
   public void testPollingReadAndStatisticsZeroAllocation()
   {
      ROS2Node node = new ROS2Node("alloc_polling_stats");
      try (SampleInfo info = new SampleInfo())
      {
         ROS2Topic<geometry_msgs.PoseStamped> topic = new ROS2Topic<>(uniqueTopicName("alloc_polling"), geometry_msgs.PoseStamped.class);
         ROS2QoSProfile qos = new ROS2QoSProfile(ROS2QoSProfile.RELIABLE);
         qos.depth(16);
         ROS2Subscription<geometry_msgs.PoseStamped> subscription = node.createSubscription(topic, qos);
         ROS2Publisher<geometry_msgs.PoseStamped> publisher = node.createPublisher(topic, qos);
         publisher.setStatisticsEnabled(true);
         subscription.setStatisticsEnabled(true);
         awaitMatched(publisher, subscription);

         geometry_msgs.PoseStamped outgoing = new geometry_msgs.PoseStamped();
         outgoing.getHeader().setFrameId("odom");
         geometry_msgs.PoseStamped incoming = new geometry_msgs.PoseStamped();
         Statistics stats = new Statistics();

         assertZeroAllocation("Polling read/readLatest + statistics", 300, 600, i ->
         {
            outgoing.getHeader().getStamp().setSec(i);
            publisher.publish(outgoing);
            while (!subscription.read(incoming, info))
            {
               LockSupport.parkNanos(50_000L);
            }
            publisher.publish(outgoing);
            while (subscription.readLatest(incoming) == 0)
            {
               LockSupport.parkNanos(50_000L);
            }
            publisher.readMessageSizeStatistics(stats);
            subscription.readMessagePeriodStatistics(stats);
            publisher.getMessageAge(Statistics.StatisticDataType.AVERAGE);
            subscription.getUnreadMessageCount();
            subscription.hasHadData();
         });
      }
      finally
      {
         node.close();
      }
   }

   @Test
   @Timeout(60)
   public void testAsyncPublishAndCallbackExecutorZeroAllocation()
   {
      ROS2CallbackExecutor executor = new ROS2CallbackExecutor("alloc-exec", 1, 64, null);
      AsyncROS2Node node = new AsyncROS2Node("alloc_async_exec", ROS2NodeOptions.defaults().callbackExecutor(executor));
      try
      {
         ROS2Topic<sensor_msgs.JointState> topic = new ROS2Topic<>(uniqueTopicName("alloc_async"), sensor_msgs.JointState.class);
         sensor_msgs.JointState incoming = new sensor_msgs.JointState();
         AtomicInteger received = new AtomicInteger();

         ROS2Subscription<sensor_msgs.JointState> subscription = node.createSubscription(topic, reader ->
         {
            if (reader.read(incoming))
            {
               received.incrementAndGet();
            }
         }, reliableKeepAll());
         AsyncROS2Publisher<sensor_msgs.JointState> publisher = node.createPublisher(topic, reliableKeepAll(), 8);
         awaitMatched(publisher, subscription);

         sensor_msgs.JointState outgoing = new sensor_msgs.JointState();
         outgoing.getHeader().setFrameId("base_link");
         for (int j = 0; j < 12; ++j)
         {
            outgoing.getName().add("joint_" + j);
            outgoing.getPosition().add(j * 0.1);
            outgoing.getVelocity().add(-j * 0.1);
            outgoing.getEffort().add(j * 0.2);
         }

         // Warm well past queue capacity (8) so every queue slot and worker thread is warmed.
         int warmup = jros2.get().intraprocessDelivery() ? 15_000 : 5_000;
         int measured = 1000;
         for (int i = 0; i < warmup; ++i)
         {
            outgoing.getHeader().getStamp().setSec(i);
            assertTrue(publisher.offer(outgoing));
            awaitCount(received, i + 1);
         }

         long pubThreadId = node.getPublishThread().getId();
         long execThreadId = executor.getWorkerThreads()[0].getId();

         long callerAlloc = -1;
         long pubThreadAlloc = -1;
         long execThreadAlloc = -1;
         int base = warmup;
         for (int attempt = 0; attempt < 3; ++attempt)
         {
            long callerBefore = currentThreadAllocatedBytes();
            long pubThreadBefore = threadAllocatedBytes(pubThreadId);
            long execThreadBefore = threadAllocatedBytes(execThreadId);

            for (int i = 0; i < measured; ++i)
            {
               outgoing.getHeader().getStamp().setSec(base + i);
               assertTrue(publisher.offer(outgoing));
               awaitCount(received, base + i + 1);
            }

            callerAlloc = currentThreadAllocatedBytes() - callerBefore;
            pubThreadAlloc = threadAllocatedBytes(pubThreadId) - pubThreadBefore;
            execThreadAlloc = threadAllocatedBytes(execThreadId) - execThreadBefore;
            if (callerAlloc == 0L && pubThreadAlloc == 0L && execThreadAlloc == 0L)
            {
               return;
            }
            base += measured;
         }

         assertEquals(0L, callerAlloc, "AsyncROS2Publisher.offer() allocated " + callerAlloc + " bytes");
         assertEquals(0L, pubThreadAlloc, "AsyncROS2Node publish thread allocated " + pubThreadAlloc + " bytes");
         assertEquals(0L, execThreadAlloc, "ROS2CallbackExecutor worker allocated " + execThreadAlloc + " bytes");
      }
      finally
      {
         node.close();
         executor.close();
      }
   }

   private static void awaitCount(AtomicInteger counter, int target)
   {
      long deadline = System.nanoTime() + 10_000_000_000L;
      while (counter.get() < target)
      {
         if (System.nanoTime() - deadline > 0)
         {
            fail("Timed out waiting for count " + target + " (at " + counter.get() + ")");
         }
         LockSupport.parkNanos(50_000L);
      }
   }
}
