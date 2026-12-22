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

import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;

/**
 * A ROS 2 service server. Reads requests from DDS topic {@code rq<service>Request} and writes replies to
 * {@code rr<service>Reply} using the same RTPS {@code related_sample_identity} correlation as {@code rmw_fastrtps}.
 * <p>
 * Create with {@link ROS2Node#createService(String, ROS2ServiceType, ROS2ServiceCallback)} or
 * {@link ROS2Node#createService(String, Class, Class, ROS2ServiceCallback)}.
 */
public class ROS2Service<Req extends ROS2Message<Req>, Res extends ROS2Message<Res>>
{
   /** Per RTPS 9.3.1.2, reader entity kinds have bit 0x04 set and writer entity kinds do not. */
   private static final byte ENTITY_KIND_IS_READER_BIT = 0x04;
   /** Maximum wait for our reply writer to match a newly discovered client's reply reader before sending. */
   private static final long CLIENT_DISCOVERY_TIMEOUT_NANOS = 1_000_000_000L;

   private final String serviceName;
   private final Class<Req> requestType;
   private final Class<Res> responseType;
   private final ROS2ServiceCallback<Req, Res> callback;
   private final DeferredCallback<Req> deferredCallback;

   private final ROS2Publisher<Res> responsePublisher;
   private final ROS2Subscription<Req> requestSubscription;

   private final Req request;
   private final Res response;
   private final Res emptyResponse;
   private final SampleInfo sampleInfo;
   private final SampleIdentity requestIdentity;
   private final SampleIdentity relatedIdentity;
   private volatile boolean closed;

   /** Internal callback for services whose replies are sent asynchronously later (e.g. action {@code get_result}). */
   interface DeferredCallback<Req>
   {
      void onRequest(Req request, SampleIdentity requestId);
   }

   ROS2Service(String serviceName,
               Class<Req> requestType,
               Class<Res> responseType,
               ROS2ServiceCallback<Req, Res> callback,
               DeferredCallback<Req> deferredCallback,
               ROS2Publisher<Res> responsePublisher,
               Function<ROS2SubscriptionCallback<Req>, ROS2Subscription<Req>> requestSubscriptionFactory)
   {
      this.serviceName = serviceName;
      this.requestType = requestType;
      this.responseType = responseType;
      this.callback = callback;
      this.deferredCallback = deferredCallback;
      this.responsePublisher = responsePublisher;

      request = ROS2Message.createInstance(requestType);
      response = ROS2Message.createInstance(responseType);
      emptyResponse = ROS2Message.createInstance(responseType);
      sampleInfo = new SampleInfo();
      requestIdentity = new SampleIdentity();
      relatedIdentity = new SampleIdentity();

      try
      {
         requestSubscription = requestSubscriptionFactory.apply(this::onRequestAvailable);
      }
      catch (RuntimeException | Error e)
      {
         sampleInfo.close();
         throw e;
      }
   }

   private void onRequestAvailable(ROS2MessageReader<Req> reader)
   {
      synchronized (request)
      {
         if (closed || !reader.read(request, sampleInfo))
         {
            return;
         }

         // Like rmw_fastrtps: use sample_identity, replacing writer_guid with related_sample_identity.writer_guid
         // when the client supplied its response reader GUID there.
         sampleInfo.getSampleIdentity(requestIdentity);
         sampleInfo.getRelatedSampleIdentity(relatedIdentity);
         if (!isZero(relatedIdentity.getWriterGuid()))
         {
            requestIdentity.getWriterGuid().set(relatedIdentity.getWriterGuid());
         }

         if (deferredCallback != null)
         {
            try
            {
               deferredCallback.onRequest(request, requestIdentity);
            }
            catch (Throwable t)
            {
               jros2.logError("Exception in service callback for " + serviceName, t);
            }
            return;
         }

         response.set(emptyResponse);
         try
         {
            callback.onRequest(request, response);
         }
         catch (Throwable t)
         {
            jros2.logError("Exception in service callback for " + serviceName + ", no response sent", t);
            return;
         }

         sendResponse(response, requestIdentity);
      }
   }

   void sendResponse(Res responseMessage, SampleIdentity requestId)
   {
      if (closed)
      {
         return;
      }

      // If the client passed its response reader GUID, wait briefly for our reply writer to finish matching it
      // so the first response to a newly discovered client is not dropped (mirrors rmw_fastrtps).
      Guid targetGuid = requestId.getWriterGuid();
      if ((targetGuid.getValue()[15] & ENTITY_KIND_IS_READER_BIT) != 0)
      {
         long deadline = System.nanoTime() + CLIENT_DISCOVERY_TIMEOUT_NANOS;
         while (!closed && !responsePublisher.isMatchedWith(targetGuid) && System.nanoTime() < deadline)
         {
            LockSupport.parkNanos(1_000_000L);
         }
      }

      if (!closed)
      {
         responsePublisher.publishWithParams(responseMessage, requestId, null);
      }
   }

   private static boolean isZero(Guid guid)
   {
      byte[] value = guid.getValue();
      for (int i = 0; i < value.length; ++i)
      {
         if (value[i] != 0)
         {
            return false;
         }
      }
      return true;
   }

   void markClosed()
   {
      closed = true;
   }

   void closeSampleInfo()
   {
      sampleInfo.close();
   }

   ROS2Publisher<Res> getResponsePublisher()
   {
      return responsePublisher;
   }

   ROS2Subscription<Req> getRequestSubscription()
   {
      return requestSubscription;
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
