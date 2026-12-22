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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * A ROS 2 service client. Writes requests to DDS topic {@code rq<service>Request} and reads replies from
 * {@code rr<service>Reply} using the same RTPS {@code related_sample_identity} correlation as {@code rmw_fastrtps}.
 * <p>
 * Create with {@link ROS2Node#createClient(String, ROS2ServiceType)} or
 * {@link ROS2Node#createClient(String, Class, Class)}.
 */
public class ROS2Client<Req extends ROS2Message<Req>, Res extends ROS2Message<Res>>
{
   private final String serviceName;
   private final Class<Req> requestType;
   private final Class<Res> responseType;

   private final ROS2Publisher<Req> requestPublisher;
   private final ROS2Subscription<Res> responseSubscription;
   private final Guid requestWriterGuid;
   private final Guid responseReaderGuid;

   /** Pending requests by request sequence number. Guarded by itself. */
   private final Map<Long, CompletableFuture<Res>> pendingRequests = new HashMap<>();
   /** Responses delivered synchronously during write (intraprocess delivery). Guarded by {@link #pendingRequests}. */
   private final Map<Long, Res> responsesDuringWrite = new HashMap<>();
   private boolean writing;

   private final SampleIdentity relatedIdentity = new SampleIdentity();
   private final SampleIdentity writtenIdentity = new SampleIdentity();
   private final SampleInfo sampleInfo = new SampleInfo();
   private final SampleIdentity responseRelatedIdentity = new SampleIdentity();
   private volatile boolean closed;

   ROS2Client(String serviceName,
              Class<Req> requestType,
              Class<Res> responseType,
              ROS2Publisher<Req> requestPublisher,
              Function<ROS2SubscriptionCallback<Res>, ROS2Subscription<Res>> responseSubscriptionFactory)
   {
      this.serviceName = serviceName;
      this.requestType = requestType;
      this.responseType = responseType;
      this.requestPublisher = requestPublisher;

      try
      {
         responseSubscription = responseSubscriptionFactory.apply(this::onResponseAvailable);
      }
      catch (RuntimeException | Error e)
      {
         sampleInfo.close();
         throw e;
      }

      requestWriterGuid = new Guid();
      requestWriterGuid.set(requestPublisher.getGuid());
      responseReaderGuid = new Guid();
      responseReaderGuid.set(responseSubscription.getGuid());
   }

   /**
    * Sends a request asynchronously. The returned future completes with the response, or fails with
    * {@link CancellationException} if this client is closed before a response arrives. Use
    * {@link CompletableFuture#get(long, TimeUnit)} to bound the wait.
    */
   public CompletableFuture<Res> sendRequest(Req request)
   {
      Objects.requireNonNull(request, "request must not be null");
      CompletableFuture<Res> future = new CompletableFuture<>();
      Res earlyResponse = null;
      IllegalStateException failure = null;

      synchronized (pendingRequests)
      {
         if (closed)
         {
            failure = new IllegalStateException("Client for " + serviceName + " is closed");
         }
         else
         {
            // Like rmw_fastrtps: attach our response reader GUID so the server replies to it
            relatedIdentity.getWriterGuid().set(responseReaderGuid);
            relatedIdentity.setSequenceNumber(SampleIdentity.UNKNOWN_SEQUENCE_NUMBER);

            boolean written;
            writing = true;
            try
            {
               written = requestPublisher.publishWithParams(request, relatedIdentity, writtenIdentity);
            }
            finally
            {
               writing = false;
            }

            if (written)
            {
               long seq = writtenIdentity.getSequenceNumber();
               earlyResponse = responsesDuringWrite.remove(seq);
               if (earlyResponse == null)
               {
                  pendingRequests.put(seq, future);
               }
            }
            else
            {
               failure = new IllegalStateException("Failed to write request for " + serviceName);
            }
         }
      }

      // Complete outside the lock so user continuations never deadlock with sendRequest/onResponseAvailable
      if (failure != null)
      {
         future.completeExceptionally(failure);
      }
      else if (earlyResponse != null)
      {
         future.complete(earlyResponse);
      }
      return future;
   }

   private void onResponseAvailable(ROS2MessageReader<Res> reader)
   {
      if (closed)
      {
         return;
      }
      Res response = ROS2Message.createInstance(responseType);
      if (!reader.read(response, sampleInfo))
      {
         return;
      }

      CompletableFuture<Res> future;
      synchronized (pendingRequests)
      {
         sampleInfo.getRelatedSampleIdentity(responseRelatedIdentity);

         // Ignore replies addressed to other clients of the same service
         Guid related = responseRelatedIdentity.getWriterGuid();
         if (!related.equals(responseReaderGuid) && !related.equals(requestWriterGuid))
         {
            return;
         }

         long seq = responseRelatedIdentity.getSequenceNumber();
         future = pendingRequests.remove(seq);
         if (future == null && writing)
         {
            responsesDuringWrite.put(seq, response);
            return;
         }
      }

      if (future != null)
      {
         future.complete(response);
      }
   }

   /**
    * @return true if a service server is matched on both request and response topics
    */
   public boolean isServiceAvailable()
   {
      return !closed && requestPublisher.getPublicationMatchedStatus() > 0 && responseSubscription.getSubscriptionMatchedStatus() > 0;
   }

   /**
    * Blocks until a service server is available or {@code timeoutMs} elapses.
    */
   public boolean waitForService(long timeoutMs)
   {
      if (closed)
      {
         return false;
      }
      if (timeoutMs <= 0)
      {
         return isServiceAvailable();
      }

      long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
      if (!requestPublisher.waitForSubscription(timeoutMs))
      {
         return false;
      }
      long remainingMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
      return responseSubscription.waitForPublisher(remainingMs) && isServiceAvailable();
   }

   public int getPendingRequestCount()
   {
      synchronized (pendingRequests)
      {
         return pendingRequests.size();
      }
   }

   void markClosedAndCancelPending()
   {
      List<CompletableFuture<Res>> toCancel;
      synchronized (pendingRequests)
      {
         if (closed)
         {
            return;
         }
         closed = true;
         toCancel = new ArrayList<>(pendingRequests.values());
         pendingRequests.clear();
         responsesDuringWrite.clear();
      }

      CancellationException cancelled = new CancellationException("Client for " + serviceName + " was closed");
      for (CompletableFuture<Res> future : toCancel)
      {
         future.completeExceptionally(cancelled);
      }
   }

   void closeSampleInfo()
   {
      sampleInfo.close();
   }

   ROS2Publisher<Req> getRequestPublisher()
   {
      return requestPublisher;
   }

   ROS2Subscription<Res> getResponseSubscription()
   {
      return responseSubscription;
   }

   public boolean isClosed()
   {
      return closed;
   }

   public String getServiceName()
   {
      return serviceName;
   }

   public Class<Req> getRequestType()
   {
      return requestType;
   }

   public Class<Res> getResponseType()
   {
      return responseType;
   }
}
