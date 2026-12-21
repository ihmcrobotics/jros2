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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReference;

import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.*;
import static us.ihmc.jros2.PubSubTestTools.*;

/**
 * Queuing, drop accounting, threading and shutdown of {@link AsyncROS2Publisher} / {@link AsyncROS2Node}.
 */
public class AsyncROS2PublisherTest
{
   private static example_interfaces.Int64 int64(long value)
   {
      example_interfaces.Int64 message = new example_interfaces.Int64();
      message.setData(value);
      return message;
   }

   /** Blocks the node's publish thread until the returned latch is released. */
   private static CountDownLatch blockPublishThread(AsyncROS2Node node) throws InterruptedException
   {
      CountDownLatch running = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      assertTrue(node.addTask(() ->
                              {
                                 running.countDown();
                                 try
                                 {
                                    release.await(60, TimeUnit.SECONDS);
                                 }
                                 catch (InterruptedException e)
                                 {
                                    Thread.currentThread().interrupt();
                                 }
                              }));
      assertTrue(running.await(30, TimeUnit.SECONDS), "publish thread did not run the task");
      return release;
   }

   @Test
   @Timeout(90)
   public void testDropsAreCountedExactlyAndQueuedMessagesArePublishedInOrderDefaultNativeAbi() throws Exception
   {
      testDropsAreCountedExactlyAndQueuedMessagesArePublishedInOrder(false);
   }

   @Test
   @Timeout(90)
   public void testDropsAreCountedExactlyAndQueuedMessagesArePublishedInOrderForcedNativeAbiV1() throws Exception
   {
      testDropsAreCountedExactlyAndQueuedMessagesArePublishedInOrder(true);
   }

   private void testDropsAreCountedExactlyAndQueuedMessagesArePublishedInOrder(boolean forceV1) throws Exception
   {
      AsyncROS2Node node = new AsyncROS2Node("async_drop_count");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_drop_count"), example_interfaces.Int64.class);
      try (AbiScope abi = abi(forceV1))
      {
         List<Long> values = new ArrayList<>();
         ROS2Subscription<example_interfaces.Int64> subscription = node.createSubscription(topic, reader ->
         {
            example_interfaces.Int64 data = reader.read();
            synchronized (values)
            {
               values.add(data.getData());
            }
         }, reliableKeepAll());
         AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll(), 8);
         abi.assertPath(publisher);
         assertEquals(8, publisher.getQueueCapacity());
         awaitMatched(publisher, subscription);

         CountDownLatch release = blockPublishThread(node);
         int accepted = 0;
         for (int i = 0; i < 20; ++i)
         {
            if (publisher.offer(int64(i)))
            {
               accepted++;
            }
         }
         assertEquals(8, accepted);
         assertEquals(12, publisher.getDroppedMessageCount());
         assertEquals(8, publisher.getQueuedMessageCount());
         publisher.publish(int64(99)); // void variant drops and counts as well
         assertEquals(13, publisher.getDroppedMessageCount());

         release.countDown();
         awaitCondition(() ->
                        {
                           synchronized (values)
                           {
                              return values.size() >= 8;
                           }
                        }, 30_000, "queued messages not published");
         waitFor(() -> false, 200);
         synchronized (values)
         {
            assertEquals(java.util.Arrays.asList(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L), values);
         }
         assertEquals(0, publisher.getQueuedMessageCount());
      }
      finally
      {
         node.close();
      }
   }

   private static geometry_msgs.Point point(long value)
   {
      geometry_msgs.Point point = new geometry_msgs.Point();
      point.setX(value);
      point.setY(2.0 * value);
      point.setZ(-value);
      return point;
   }

   /**
    * One or several producers publish as fast as they can into a small queue. Every published message must be consistent
    * (a torn copy would mix two messages), arrive at most once and in per-producer order, and received + dropped must
    * equal offered.
    */
   @Test
   @Timeout(180)
   public void testNoTornOrDuplicateMessagesAndExactAccountingSingleProducer() throws Exception
   {
      testNoTornOrDuplicateMessagesAndExactAccounting(1);
   }

   @Test
   @Timeout(180)
   public void testNoTornOrDuplicateMessagesAndExactAccountingFourProducers() throws Exception
   {
      testNoTornOrDuplicateMessagesAndExactAccounting(4);
   }

   private void testNoTornOrDuplicateMessagesAndExactAccounting(int producers) throws Exception
   {
      final int perProducer = producers == 1 ? 5000 : 2000;
      final long producerStride = 1_000_000L;
      AsyncROS2Node node = new AsyncROS2Node("async_torn_" + producers);
      ROS2Topic<geometry_msgs.Point> topic = new ROS2Topic<>(uniqueTopicName("async_torn"), geometry_msgs.Point.class);
      try
      {
         ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
         AtomicInteger received = new AtomicInteger();
         AtomicLongArray lastValue = new AtomicLongArray(producers);
         for (int p = 0; p < producers; ++p)
         {
            lastValue.set(p, -1);
         }
         geometry_msgs.Point incoming = new geometry_msgs.Point();
         ROS2Subscription<geometry_msgs.Point> subscription = node.createSubscription(topic, reader ->
         {
            if (!reader.read(incoming))
            {
               errors.add("read returned false");
               return;
            }
            long value = (long) incoming.getX();
            if (incoming.getY() != 2.0 * value || incoming.getZ() != -value)
            {
               errors.add("torn message: " + incoming.getX() + ", " + incoming.getY() + ", " + incoming.getZ());
            }
            int producer = (int) (value / producerStride);
            long sequence = value % producerStride;
            if (producer < 0 || producer >= lastValue.length())
            {
               errors.add("unknown producer in " + value);
            }
            else if (sequence <= lastValue.getAndSet(producer, sequence))
            {
               errors.add("duplicate or reordered message " + value);
            }
            received.incrementAndGet();
         }, reliableKeepAll());
         AsyncROS2Publisher<geometry_msgs.Point> publisher = node.createPublisher(topic, reliableKeepAll(), 16);
         awaitMatched(publisher, subscription);

         CyclicBarrier start = new CyclicBarrier(producers);
         List<Thread> threads = new ArrayList<>();
         AtomicReference<Throwable> failure = new AtomicReference<>();
         for (int p = 0; p < producers; ++p)
         {
            final long base = p * producerStride;
            Thread thread = new Thread(() ->
            {
               geometry_msgs.Point message = new geometry_msgs.Point();
               try
               {
                  start.await();
                  for (long i = 0; i < perProducer; ++i)
                  {
                     long value = base + i;
                     message.setX(value);
                     message.setY(2.0 * value);
                     message.setZ(-value);
                     publisher.publish(message); // copied: the message is reused immediately
                  }
               }
               catch (Throwable e)
               {
                  failure.compareAndSet(null, e);
               }
            }, "async-producer-" + p);
            threads.add(thread);
            thread.start();
         }
         for (Thread thread : threads)
         {
            thread.join();
         }
         assertNull(failure.get(), () -> "producer failed: " + failure.get());

         long total = (long) producers * perProducer;
         awaitCondition(() -> received.get() + publisher.getDroppedMessageCount() >= total || !errors.isEmpty(),
                        60_000,
                        "received " + received.get() + " + dropped " + publisher.getDroppedMessageCount() + " of " + total);
         waitFor(() -> false, 200);
         assertTrue(errors.isEmpty(), () -> errors.size() + " errors, first: " + errors.peek());
         assertEquals(total, received.get() + publisher.getDroppedMessageCount());
         assertTrue(received.get() > 0);
      }
      finally
      {
         node.close();
      }
   }

   @Test
   @Timeout(60)
   public void testOfferAfterDestroyReturnsFalseAndOtherPublishersKeepWorking() throws Exception
   {
      AsyncROS2Node node = new AsyncROS2Node("async_destroy");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_destroy"), example_interfaces.Int64.class);
      try
      {
         AtomicInteger received = new AtomicInteger();
         ROS2Subscription<example_interfaces.Int64> subscription = node.createSubscription(topic, reader ->
         {
            if (reader.read() != null)
            {
               received.incrementAndGet();
            }
         }, reliableKeepAll());
         AsyncROS2Publisher<example_interfaces.Int64> doomed = node.createPublisher(topic, reliableKeepAll(), 32);
         AsyncROS2Publisher<example_interfaces.Int64> survivor = node.createPublisher(topic, reliableKeepAll(), 32);
         awaitMatched(doomed, subscription);
         awaitMatched(survivor, subscription);

         AtomicBoolean running = new AtomicBoolean(true);
         AtomicReference<Throwable> failure = new AtomicReference<>();
         Thread producer = new Thread(() ->
         {
            example_interfaces.Int64 message = int64(1);
            try
            {
               while (running.get())
               {
                  doomed.publish(message);
                  Thread.yield();
               }
            }
            catch (Throwable e)
            {
               failure.compareAndSet(null, e);
            }
         }, "async-destroy-producer");
         producer.start();
         awaitCondition(() -> received.get() > 20, 30_000, "nothing published before destroy");

         assertTrue(node.destroyPublisher(doomed));
         assertTrue(doomed.isClosed());
         assertTrue(doomed.isNativeReleased());
         long droppedBefore = doomed.getDroppedMessageCount();
         assertFalse(doomed.offer(int64(2)), "closed publishers reject offers");
         assertEquals(droppedBefore, doomed.getDroppedMessageCount(), "rejections after close are not drops");
         running.set(false);
         producer.join();
         assertNull(failure.get(), () -> "publish threw: " + failure.get());

         int before = received.get();
         for (int i = 0; i < 10; ++i)
         {
            assertTrue(survivor.offer(int64(i)));
         }
         awaitCondition(() -> received.get() >= before + 10, 30_000, "the other publisher stopped working");
      }
      finally
      {
         node.close();
      }
   }

   /**
    * close() lets the publish thread write what is already queued before the publishers are destroyed.
    */
   @Test
   @Timeout(60)
   public void testCloseWritesQueuedMessagesFirst() throws Exception
   {
      AsyncROS2Node node = new AsyncROS2Node("async_close_drain");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_close_drain"), example_interfaces.Int64.class);
      AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll(), 32);
      publisher.setStatisticsEnabled(true);

      CountDownLatch release = blockPublishThread(node);
      for (int i = 0; i < 10; ++i)
      {
         assertTrue(publisher.offer(int64(i)));
      }
      Thread releaser = new Thread(() ->
      {
         try
         {
            Thread.sleep(200);
         }
         catch (InterruptedException e)
         {
            Thread.currentThread().interrupt();
         }
         release.countDown();
      });
      releaser.start();
      node.close();
      releaser.join();

      Statistics statistics = new Statistics();
      publisher.readMessageSizeStatistics(statistics);
      assertEquals(10, statistics.get(Statistics.StatisticDataType.SAMPLE_COUNT), "queued messages were written before close");
      assertTrue(publisher.isClosed());
      assertTrue(publisher.isNativeReleased());
      assertFalse(node.getPublishThread().isAlive());
      assertFalse(publisher.offer(int64(1)));
      assertFalse(node.addTask(() -> { }), "no tasks after close");
   }

   /**
    * If the publish thread does not stop in time (here: blocked in a task that ignores interrupts), close() interrupts it,
    * gives up waiting and still closes safely.
    */
   @Test
   @Timeout(60)
   public void testCloseIsSafeWhenThePublishThreadIsStuck() throws Exception
   {
      AsyncROS2Node node = new AsyncROS2Node("async_close_stuck");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_close_stuck"), example_interfaces.Int64.class);
      AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll(), 8);

      CountDownLatch stuck = new CountDownLatch(1);
      AtomicInteger interrupts = new AtomicInteger();
      assertTrue(node.addTask(() ->
                              {
                                 stuck.countDown();
                                 long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                                 long remaining;
                                 while ((remaining = deadline - System.nanoTime()) > 0)
                                 {
                                    try
                                    {
                                       Thread.sleep(TimeUnit.NANOSECONDS.toMillis(remaining) + 1);
                                    }
                                    catch (InterruptedException e)
                                    {
                                       interrupts.incrementAndGet();
                                    }
                                 }
                              }));
      assertTrue(stuck.await(30, TimeUnit.SECONDS));
      for (int i = 0; i < 5; ++i)
      {
         assertTrue(publisher.offer(int64(i)));
      }

      long start = System.nanoTime();
      node.close();
      long closeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
      assertTrue(closeMs >= 2_500, "close waited " + closeMs + " ms for the publish thread");
      assertTrue(interrupts.get() > 0, "close interrupted the stuck publish thread");
      assertTrue(publisher.isClosed());
      assertTrue(publisher.isNativeReleased());

      // The thread wakes up later, finds closed publishers and exits without touching freed natives.
      node.getPublishThread().join(30_000);
      assertFalse(node.getPublishThread().isAlive());
   }

   @Test
   @Timeout(60)
   public void testPublishThreadComesFromTheThreadFactory()
   {
      AtomicInteger created = new AtomicInteger();
      ThreadFactory factory = runnable ->
      {
         created.incrementAndGet();
         Thread thread = new Thread(runnable, "jros2-test-rt-publisher");
         thread.setDaemon(true);
         return thread;
      };
      AsyncROS2Node node = new AsyncROS2Node("async_thread_factory", ROS2NodeOptions.defaults(), factory);
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_thread_factory"), example_interfaces.Int64.class);
      try
      {
         assertEquals(1, created.get());
         assertEquals("jros2-test-rt-publisher", node.getPublishThread().getName());
         assertTrue(node.isAsync());

         AtomicReference<String> deliveryThread = new AtomicReference<>();
         ROS2Subscription<example_interfaces.Int64> subscription = node.createSubscription(topic, reader ->
         {
            reader.read();
            deliveryThread.compareAndSet(null, Thread.currentThread().getName());
         }, reliableKeepAll());
         AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll());
         assertEquals(AsyncROS2Node.DEFAULT_QUEUE_CAPACITY, publisher.getQueueCapacity());
         awaitMatched(publisher, subscription);
         publisher.publish(int64(1));
         awaitCondition(() -> deliveryThread.get() != null, 30_000, "message not delivered");
         if (intraprocessDelivery())
         {
            assertEquals("jros2-test-rt-publisher", deliveryThread.get(), "intraprocess delivery runs on the publish thread");
         }
      }
      finally
      {
         node.close();
      }
   }

   private static void setPoses(geometry_msgs.PoseArray message, int size, long value)
   {
      message.getPoses().clear();
      for (int i = 0; i < size; ++i)
      {
         geometry_msgs.Point position = message.getPoses().add().getPosition();
         position.setX(value);
         position.setY(i);
      }
      message.getHeader().setFrameId("frame_" + value);
   }

   /** @return an error text if {@code message} is not what {@link #setPoses} wrote for {@code value}, else null */
   private static String checkPoses(geometry_msgs.PoseArray message, int expectedSize, long value)
   {
      if (message.getPoses().size() != expectedSize)
      {
         return "message " + value + " has " + message.getPoses().size() + " poses instead of " + expectedSize;
      }
      for (int i = 0; i < expectedSize; ++i)
      {
         geometry_msgs.Point position = message.getPoses().get(i).getPosition();
         if (position.getX() != value || position.getY() != i)
         {
            return "torn message " + value + ": pose " + i + " is (" + position.getX() + ", " + position.getY() + ")";
         }
      }
      return ("frame_" + value).contentEquals(message.getHeader().getFrameId()) ? null : "torn message " + value + ": " + message.getHeader().getFrameId();
   }

   /**
    * The slots that the first publish prepares hold independent deep copies: while the messages wait in the queue, the
    * caller changes the nested elements of its message (in place, and with fewer and with more of them than the first
    * message had, so that a slot has to grow), and every message still arrives as it was when it was published.
    */
   @Test
   @Timeout(90)
   public void testPreparedSlotsHoldIndependentCopiesAndCanGrow() throws Exception
   {
      int capacity = 8;
      int[] sizes = {4, 4, 2, 4, 9, 1, 20, 4};
      AsyncROS2Node node = new AsyncROS2Node("async_prepared_slots");
      ROS2Topic<geometry_msgs.PoseArray> topic = new ROS2Topic<>(uniqueTopicName("async_prepared_slots"), geometry_msgs.PoseArray.class);
      try
      {
         ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
         AtomicInteger received = new AtomicInteger();
         ROS2Subscription<geometry_msgs.PoseArray> subscription = node.createSubscription(topic, reader ->
         {
            int i = received.getAndIncrement();
            geometry_msgs.PoseArray message = reader.read();
            String error = message == null ? "read returned null" : checkPoses(message, sizes[i], i);
            if (error != null)
            {
               errors.add(error);
            }
         }, reliableKeepAll());
         AsyncROS2Publisher<geometry_msgs.PoseArray> publisher = node.createPublisher(topic, reliableKeepAll(), capacity);
         awaitMatched(publisher, subscription);

         CountDownLatch release = blockPublishThread(node);
         geometry_msgs.PoseArray message = new geometry_msgs.PoseArray();
         for (int i = 0; i < capacity; ++i)
         {
            setPoses(message, sizes[i], i);
            assertTrue(publisher.offer(message));
         }
         setPoses(message, sizes[0], -1);
         assertFalse(publisher.offer(message), "the queue is full");
         assertEquals(capacity, publisher.getQueuedMessageCount());
         release.countDown();

         awaitCondition(() -> received.get() >= capacity, 30_000, "received " + received.get() + " of " + capacity);
         assertTrue(errors.isEmpty(), () -> errors.size() + " errors, first: " + errors.peek());
         assertEquals(1, publisher.getDroppedMessageCount());
      }
      finally
      {
         node.close();
      }
   }

   /**
    * Several producers race for the first publish of new publishers, with messages of different sizes on a queue that
    * wraps around while the slots are being prepared: no producer may write into a slot another thread uses, whichever
    * thread prepares the slots.
    */
   @Test
   @Timeout(180)
   public void testConcurrentFirstPublishes() throws Exception
   {
      int producers = 4;
      int perProducer = 40;
      int capacity = 8;
      AsyncROS2Node node = new AsyncROS2Node("async_concurrent_first");
      try
      {
         for (int round = 0; round < 25; ++round)
         {
            ROS2Topic<geometry_msgs.PoseArray> topic = new ROS2Topic<>(uniqueTopicName("async_concurrent_first"), geometry_msgs.PoseArray.class);
            ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
            AtomicInteger received = new AtomicInteger();
            ROS2Subscription<geometry_msgs.PoseArray> subscription = node.createSubscription(topic, reader ->
            {
               geometry_msgs.PoseArray message = reader.read();
               String error;
               if (message == null || message.getPoses().size() == 0)
               {
                  error = "no message or no poses";
               }
               else
               {
                  error = checkPoses(message, message.getPoses().size(), (long) message.getPoses().get(0).getPosition().getX());
               }
               if (error != null)
               {
                  errors.add(error);
               }
               received.incrementAndGet();
            }, reliableKeepAll());
            AsyncROS2Publisher<geometry_msgs.PoseArray> publisher = node.createPublisher(topic, reliableKeepAll(), capacity);
            awaitMatched(publisher, subscription);

            CyclicBarrier start = new CyclicBarrier(producers);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            List<Thread> threads = new ArrayList<>();
            for (int p = 0; p < producers; ++p)
            {
               final int producer = p;
               Thread thread = new Thread(() ->
               {
                  geometry_msgs.PoseArray message = new geometry_msgs.PoseArray();
                  try
                  {
                     start.await();
                     for (int i = 0; i < perProducer; ++i)
                     {
                        setPoses(message, 1 + (producer * 7 + i) % 16, producer * 1000L + i);
                        publisher.publish(message);
                     }
                  }
                  catch (Throwable e)
                  {
                     failure.compareAndSet(null, e);
                  }
               }, "async-first-producer-" + p);
               threads.add(thread);
               thread.start();
            }
            for (Thread thread : threads)
            {
               thread.join();
            }
            assertNull(failure.get(), () -> "producer failed: " + failure.get());

            long total = (long) producers * perProducer;
            awaitCondition(() -> received.get() + publisher.getDroppedMessageCount() >= total, 30_000,
                           "received " + received.get() + " + dropped " + publisher.getDroppedMessageCount() + " of " + total);
            assertTrue(errors.isEmpty(), () -> errors.size() + " errors, first: " + errors.peek());
            assertEquals(total, received.get() + publisher.getDroppedMessageCount());
            assertTrue(received.get() > 0);
            node.destroyPublisher(publisher);
            node.destroySubscription(subscription);
         }
      }
      finally
      {
         node.close();
      }
   }

   /**
    * A message whose copy fails on demand: a negative x is a message that the type rejects (like a sequence over its bound).
    * Public, with a public constructor: the publisher creates its slots by reflection.
    */
   public static final class FailingCopyPoint extends geometry_msgs.Point
   {
      static final AtomicInteger COPIES = new AtomicInteger();
      /** The copy with this number (from {@link #COPIES}) runs out of memory. */
      static volatile int outOfMemoryAtCopy = -1;

      public FailingCopyPoint()
      {
      }

      @Override
      public void set(geometry_msgs.Point from)
      {
         if (COPIES.incrementAndGet() == outOfMemoryAtCopy)
         {
            throw new OutOfMemoryError("test");
         }
         if (from.getX() < 0)
         {
            throw new IllegalArgumentException("test");
         }
         super.set(from);
      }
   }

   @SuppressWarnings({"unchecked", "rawtypes"})
   private static ROS2Topic<geometry_msgs.Point> failingCopyTopic(String name)
   {
      return new ROS2Topic<>(uniqueTopicName(name), (Class<geometry_msgs.Point>) (Class) FailingCopyPoint.class);
   }

   private static geometry_msgs.Point point(double x)
   {
      geometry_msgs.Point message = new geometry_msgs.Point();
      message.setX(x);
      return message;
   }

   /**
    * A message that cannot be copied throws to the caller, counts as dropped, and leaves the queue usable for later messages.
    */
   @Test
   @Timeout(60)
   public void testFirstPublishOfAMessageThatCannotBeCopied()
   {
      int capacity = 4;
      AsyncROS2Node node = new AsyncROS2Node("async_first_copy_fails");
      ROS2Topic<geometry_msgs.Point> topic = failingCopyTopic("async_first_copy_fails");
      try
      {
         ROS2Subscription<geometry_msgs.Point> subscription = node.createSubscription(topic, reliableKeepAll());
         AsyncROS2Publisher<geometry_msgs.Point> publisher = node.createPublisher(topic, reliableKeepAll(), capacity);
         awaitMatched(publisher, subscription);

         FailingCopyPoint.outOfMemoryAtCopy = -1;
         FailingCopyPoint.COPIES.set(0);
         assertThrows(IllegalArgumentException.class, () -> publisher.offer(point(-1.0)));
         awaitCondition(() -> publisher.getDroppedMessageCount() == 1, 30_000, "the message that cannot be copied counts as dropped");

         FailingCopyPoint.COPIES.set(0);
         assertTrue(publisher.offer(point(1.0)));
         assertEquals(1, FailingCopyPoint.COPIES.get(), "one copy into the claimed slot");
         assertTrue(publisher.offer(point(2.0)));
         assertEquals(2, FailingCopyPoint.COPIES.get(), "one copy per offer");
         awaitCondition(() -> subscription.getUnreadMessageCount() == 2, 30_000, "the valid messages arrive");
      }
      finally
      {
         node.close();
      }
   }

   /** Passing null to offer() fails fast with NullPointerException without corrupting slots or drop counts. */
   @Test
   @Timeout(60)
   public void testOfferNullThrowsWithoutDroppingAndQueueStillWorks()
   {
      AsyncROS2Node node = new AsyncROS2Node("async_offer_null");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_offer_null"), example_interfaces.Int64.class);
      try
      {
         ROS2Subscription<example_interfaces.Int64> subscription = node.createSubscription(topic, reliableKeepAll());
         AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll(), 2);
         awaitMatched(publisher, subscription);

         assertThrows(NullPointerException.class, () -> publisher.offer(null));
         assertEquals(0, publisher.getDroppedMessageCount());
         assertTrue(publisher.offer(int64(42)));
         awaitCondition(() -> subscription.getUnreadMessageCount() == 1, 30_000, "valid message after null offer arrives");
      }
      finally
      {
         node.close();
      }
   }

   @Test
   @Timeout(60)
   public void testUnserializableMessageIsDroppedAndPublishingContinues()
   {
      List<LogRecord> severe = new ArrayList<>();
      Handler handler = captureSevere(severe);
      jros2.getLogger().addHandler(handler);
      AsyncROS2Node node = new AsyncROS2Node("async_unserializable");
      try
      {
         ROS2Topic<std_msgs.String_> topic = new ROS2Topic<>(uniqueTopicName("async_unserializable"), std_msgs.String_.class);
         List<String> received = new ArrayList<>();
         ROS2Subscription<std_msgs.String_> subscription = node.createSubscription(topic, reader ->
         {
            std_msgs.String_ message = reader.read();
            if (message != null)
            {
               synchronized (received)
               {
                  received.add(message.getData().toString());
               }
            }
         }, reliableKeepAll());
         AsyncROS2Publisher<std_msgs.String_> publisher = node.createPublisher(topic, reliableKeepAll(), 8);
         awaitMatched(publisher, subscription);

         std_msgs.String_ before = new std_msgs.String_();
         before.setData("before");
         std_msgs.String_ bad = new std_msgs.String_();
         bad.setData("embedded\0NUL");
         std_msgs.String_ after = new std_msgs.String_();
         after.setData("after");

         assertTrue(publisher.offer(before));
         assertTrue(publisher.offer(bad), "the message is queued; it fails on the publish thread");
         assertTrue(publisher.offer(after));

         awaitCondition(() ->
                        {
                           synchronized (received)
                           {
                              return received.size() >= 2;
                           }
                        }, 30_000, "the messages around the failing one were not published");
         LogRecord record = awaitSevere(severe, "Failed to publish a queued message on topic '" + topic.getName() + "'");
         assertInstanceOf(IllegalArgumentException.class, record.getThrown());
         assertEquals(1, publisher.getDroppedMessageCount(), "the failing message is counted as dropped");
         synchronized (received)
         {
            assertEquals(List.of("before", "after"), received);
         }
         assertFalse(publisher.isClosed());
      }
      finally
      {
         node.close();
         jros2.getLogger().removeHandler(handler);
      }
   }

   @Test
   @Timeout(60)
   public void testFailingTaskIsLoggedAndLaterTasksRun() throws InterruptedException
   {
      List<LogRecord> severe = new ArrayList<>();
      Handler handler = captureSevere(severe);
      jros2.getLogger().addHandler(handler);
      AsyncROS2Node node = new AsyncROS2Node("async_failing_task");
      try
      {
         assertFalse(node.addTask(null));
         assertTrue(node.addTask(() ->
         {
            throw new IllegalStateException("boom from a publish thread task");
         }));
         CountDownLatch ran = new CountDownLatch(1);
         assertTrue(node.addTask(ran::countDown));
         assertTrue(ran.await(30, TimeUnit.SECONDS), "a task after the failing one did not run");
         LogRecord record = awaitSevere(severe, "A task on ");
         assertSame(IllegalStateException.class, record.getThrown().getClass());
         assertEquals("boom from a publish thread task", record.getThrown().getMessage());
      }
      finally
      {
         node.close();
         jros2.getLogger().removeHandler(handler);
      }
      assertFalse(node.addTask(() ->
      {
      }), "a closed node rejects tasks");
   }

   @Test
   @Timeout(60)
   public void testDomainConstructors()
   {
      int domainId = jros2.get().rosDomainId();
      AsyncROS2Node withDomain = new AsyncROS2Node("async_domain", domainId);
      AsyncROS2Node withTransports = new AsyncROS2Node("async_domain_transports", domainId, us.ihmc.fastddsjava.profiles.TransportDescriptorTypeTools.createUDPv4Descriptor());
      try
      {
         assertEquals(domainId, withDomain.getDomainId());
         assertEquals(domainId, withTransports.getDomainId());
      }
      finally
      {
         withDomain.close();
         withTransports.close();
      }
   }

   private static Handler captureSevere(List<LogRecord> severe)
   {
      return new Handler()
      {
         @Override
         public void publish(LogRecord record)
         {
            if (record.getLevel() == Level.SEVERE)
            {
               synchronized (severe)
               {
                  severe.add(record);
               }
            }
         }

         @Override
         public void flush()
         {
         }

         @Override
         public void close()
         {
         }
      };
   }

   private static LogRecord awaitSevere(List<LogRecord> severe, String messagePart)
   {
      LogRecord[] found = new LogRecord[1];
      awaitCondition(() ->
                     {
                        synchronized (severe)
                        {
                           for (LogRecord record : severe)
                           {
                              if (record.getMessage() != null && record.getMessage().contains(messagePart))
                              {
                                 found[0] = record;
                                 return true;
                              }
                           }
                           return false;
                        }
                     }, 30_000, "no SEVERE log record containing '" + messagePart + "'");
      return found[0];
   }

   @Test
   @Timeout(60)
   public void testConstructorAndCreationValidation()
   {
      int domainId = jros2.get().rosDomainId();
      AsyncROS2Node node = new AsyncROS2Node("async_validation", ROS2NodeOptions.defaults().domainId(domainId));
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_validation"), example_interfaces.Int64.class);
      try
      {
         assertEquals(domainId, node.getDomainId());
         assertThrows(IllegalArgumentException.class, () -> node.createPublisher(topic, reliableKeepAll(), 0));
         ROS2Publisher<example_interfaces.Int64> viaBaseSignature = node.createPublisher(topic);
         assertTrue(viaBaseSignature instanceof AsyncROS2Publisher);
         assertEquals(1, node.createPublisher(topic, reliableKeepAll(), 1).getQueueCapacity());
      }
      finally
      {
         node.close();
      }

      assertThrows(IllegalStateException.class, () -> new AsyncROS2Node("async_null_thread", ROS2NodeOptions.defaults(), runnable -> null));
   }

   /**
    * The queue is allocated after the DataWriter exists. If that fails (here: a capacity no array can hold), the writer
    * must be deleted again; a leaked writer stays matched to subscriptions and keeps its participant alive.
    */
   @Test
   @Timeout(60)
   public void testQueueAllocationFailureReleasesTheDataWriter() throws Exception
   {
      AsyncROS2Node node = new AsyncROS2Node("async_queue_allocation_failure");
      ROS2Node subscriberNode = new ROS2Node("async_queue_allocation_failure_sub");
      ROS2Topic<example_interfaces.Int64> topic = new ROS2Topic<>(uniqueTopicName("async_queue_allocation_failure"), example_interfaces.Int64.class);
      try
      {
         ROS2Subscription<example_interfaces.Int64> subscription = subscriberNode.createSubscription(topic, reliableKeepAll());
         assertThrows(OutOfMemoryError.class, () -> node.createPublisher(topic, reliableKeepAll(), Integer.MAX_VALUE));
         assertTrue(node.getPublishers().isEmpty());

         AsyncROS2Publisher<example_interfaces.Int64> publisher = node.createPublisher(topic, reliableKeepAll(), 4);
         awaitMatched(publisher, subscription);
         // The failed writer was created first, so it would have been discovered by now.
         Thread.sleep(500);
         assertEquals(1, subscription.getSubscriptionMatchedStatus(), "the writer of the failed publisher was not deleted");

         assertTrue(publisher.offer(new example_interfaces.Int64()));
         awaitCondition(() -> subscription.getUnreadMessageCount() == 1, 30_000, "the node keeps working");
      }
      finally
      {
         node.close();
         subscriberNode.close();
      }
   }
}
