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

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * Type descriptor for a ROS 2 action: bundles its goal, result, feedback, and the five derived action message types
 * without reflection.
 * <p>
 * Generated action descriptors expose a constant {@code TYPE} (for example {@code example_interfaces.Fibonacci.TYPE}).
 */
public final class ROS2ActionType<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
{
   /** Implemented by generated {@code *_SendGoal_Request} action messages. */
   public interface SendGoalRequest<G extends ROS2Message<G>>
   {
      unique_identifier_msgs.UUID getGoalId();

      G getGoal();
   }

   /** Implemented by generated {@code *_SendGoal_Response} action messages. */
   public interface SendGoalResponse
   {
      boolean getAccepted();

      void setAccepted(boolean accepted);

      builtin_interfaces.Time getStamp();
   }

   /** Implemented by generated {@code *_GetResult_Request} action messages. */
   public interface GetResultRequest
   {
      unique_identifier_msgs.UUID getGoalId();
   }

   /** Implemented by generated {@code *_GetResult_Response} action messages. */
   public interface GetResultResponse<R extends ROS2Message<R>>
   {
      byte getStatus();

      void setStatus(byte status);

      R getResult();
   }

   /** Implemented by generated {@code *_FeedbackMessage} action messages. */
   public interface FeedbackMessage<F extends ROS2Message<F>>
   {
      unique_identifier_msgs.UUID getGoalId();

      F getFeedback();
   }

   /** Strongly-typed wire bridge capturing the five derived action message types without reflection. */
   interface WireAdapter<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
   {
      ROS2Service<?, ?> createSendGoalService(ROS2Node node, String serviceName, BiConsumer<SendGoalRequest<G>, SendGoalResponse> handler);

      ROS2Service<?, ?> createGetResultService(ROS2Node node, String serviceName, BiConsumer<GetResultRequest, SampleIdentity> handler);

      void sendGetResultResponse(ROS2Service<?, ?> service, SampleIdentity requestId, ROS2GoalStatus status, R result);

      ROS2Publisher<?> createFeedbackPublisher(ROS2Node node, String topicName);

      void publishFeedback(ROS2Publisher<?> publisher, UUID goalId, F feedback);

      ROS2Client<?, ?> createSendGoalClient(ROS2Node node, String serviceName);

      CompletableFuture<SendGoalResponse> sendGoalRequest(ROS2Client<?, ?> client, UUID goalId, G goal);

      ROS2Client<?, ?> createGetResultClient(ROS2Node node, String serviceName);

      CompletableFuture<GetResultResponse<R>> sendGetResultRequest(ROS2Client<?, ?> client, UUID goalId);

      ROS2Subscription<?> createFeedbackSubscription(ROS2Node node, String topicName, BiConsumer<UUID, F> handler);
   }

   private final Class<G> goalType;
   private final Class<R> resultType;
   private final Class<F> feedbackType;
   private final WireAdapter<G, R, F> wireAdapter;

   private ROS2ActionType(Class<G> goalType, Class<R> resultType, Class<F> feedbackType, WireAdapter<G, R, F> wireAdapter)
   {
      this.goalType = Objects.requireNonNull(goalType, "goalType must not be null");
      this.resultType = Objects.requireNonNull(resultType, "resultType must not be null");
      this.feedbackType = Objects.requireNonNull(feedbackType, "feedbackType must not be null");
      this.wireAdapter = wireAdapter;
   }

   /**
    * Creates a type-safe action descriptor from all eight generated classes of a ROS 2 {@code .action} definition.
    */
   public static <G extends ROS2Message<G>,
                  R extends ROS2Message<R>,
                  F extends ROS2Message<F>,
                  SGReq extends ROS2Message<SGReq> & SendGoalRequest<G>,
                  SGRes extends ROS2Message<SGRes> & SendGoalResponse,
                  GRReq extends ROS2Message<GRReq> & GetResultRequest,
                  GRRes extends ROS2Message<GRRes> & GetResultResponse<R>,
                  FbMsg extends ROS2Message<FbMsg> & FeedbackMessage<F>>
   ROS2ActionType<G, R, F> of(Class<G> goalType,
                              Class<R> resultType,
                              Class<F> feedbackType,
                              Class<SGReq> sendGoalRequestType,
                              Class<SGRes> sendGoalResponseType,
                              Class<GRReq> getResultRequestType,
                              Class<GRRes> getResultResponseType,
                              Class<FbMsg> feedbackMessageType,
                              String sendGoalServiceTypeHash,
                              String getResultServiceTypeHash)
   {
      ROS2ServiceType<SGReq, SGRes> sendGoalType = new ROS2ServiceType<>(sendGoalRequestType, sendGoalResponseType, sendGoalServiceTypeHash);
      ROS2ServiceType<GRReq, GRRes> getResultType = new ROS2ServiceType<>(getResultRequestType, getResultResponseType, getResultServiceTypeHash);
      Objects.requireNonNull(feedbackMessageType, "feedbackMessageType must not be null");

      WireAdapter<G, R, F> adapter = new WireAdapter<G, R, F>()
      {
         @Override
         public ROS2Service<SGReq, SGRes> createSendGoalService(ROS2Node node, String serviceName, BiConsumer<SendGoalRequest<G>, SendGoalResponse> handler)
         {
            return node.createInternalService(serviceName, sendGoalType, handler::accept, null, ROS2QoSProfile.SERVICES_DEFAULT);
         }

         @Override
         public ROS2Service<GRReq, GRRes> createGetResultService(ROS2Node node, String serviceName, BiConsumer<GetResultRequest, SampleIdentity> handler)
         {
            return node.createInternalService(serviceName, getResultType, null, handler::accept, ROS2QoSProfile.SERVICES_DEFAULT);
         }

         @Override
         @SuppressWarnings("unchecked")
         public void sendGetResultResponse(ROS2Service<?, ?> service, SampleIdentity requestId, ROS2GoalStatus status, R result)
         {
            GRRes response = ROS2Message.createInstance(getResultResponseType);
            response.setStatus(status.getId());
            if (result != null)
            {
               response.getResult().set(result);
            }
            ((ROS2Service<GRReq, GRRes>) service).sendResponse(response, requestId);
         }

         @Override
         public ROS2Publisher<FbMsg> createFeedbackPublisher(ROS2Node node, String topicName)
         {
            return node.createRawTopicPublisher(new ROS2Topic<>(topicName, feedbackMessageType, ROS2QoSProfile.DEFAULT), ROS2QoSProfile.DEFAULT, false);
         }

         @Override
         @SuppressWarnings("unchecked")
         public void publishFeedback(ROS2Publisher<?> publisher, UUID goalId, F feedback)
         {
            FbMsg message = ROS2Message.createInstance(feedbackMessageType);
            toMessage(goalId, message.getGoalId());
            if (feedback != null)
            {
               message.getFeedback().set(feedback);
            }
            ((ROS2Publisher<FbMsg>) publisher).publish(message);
         }

         @Override
         public ROS2Client<SGReq, SGRes> createSendGoalClient(ROS2Node node, String serviceName)
         {
            return node.createInternalClient(serviceName, sendGoalType, ROS2QoSProfile.SERVICES_DEFAULT);
         }

         @Override
         @SuppressWarnings("unchecked")
         public CompletableFuture<SendGoalResponse> sendGoalRequest(ROS2Client<?, ?> client, UUID goalId, G goal)
         {
            SGReq request = ROS2Message.createInstance(sendGoalRequestType);
            toMessage(goalId, request.getGoalId());
            request.getGoal().set(goal);
            return ((ROS2Client<SGReq, SGRes>) client).sendRequest(request).thenApply(res -> res);
         }

         @Override
         public ROS2Client<GRReq, GRRes> createGetResultClient(ROS2Node node, String serviceName)
         {
            return node.createInternalClient(serviceName, getResultType, ROS2QoSProfile.SERVICES_DEFAULT);
         }

         @Override
         @SuppressWarnings("unchecked")
         public CompletableFuture<GetResultResponse<R>> sendGetResultRequest(ROS2Client<?, ?> client, UUID goalId)
         {
            GRReq request = ROS2Message.createInstance(getResultRequestType);
            toMessage(goalId, request.getGoalId());
            return ((ROS2Client<GRReq, GRRes>) client).sendRequest(request).thenApply(res -> res);
         }

         @Override
         public ROS2Subscription<FbMsg> createFeedbackSubscription(ROS2Node node, String topicName, BiConsumer<UUID, F> handler)
         {
            return node.createRawTopicSubscription(new ROS2Topic<>(topicName, feedbackMessageType, ROS2QoSProfile.DEFAULT), reader ->
            {
               FbMsg message = ROS2Message.createInstance(feedbackMessageType);
               if (reader.read(message))
               {
                  F copy = ROS2Message.createInstance(feedbackType);
                  copy.set(message.getFeedback());
                  handler.accept(toUUID(message.getGoalId()), copy);
               }
            }, ROS2QoSProfile.DEFAULT, false);
         }
      };

      return new ROS2ActionType<>(goalType, resultType, feedbackType, adapter);
   }

   public Class<G> getGoalType()
   {
      return goalType;
   }

   public Class<R> getResultType()
   {
      return resultType;
   }

   public Class<F> getFeedbackType()
   {
      return feedbackType;
   }

   WireAdapter<G, R, F> wire()
   {
      return wireAdapter;
   }

   G newGoal()
   {
      return ROS2Message.createInstance(goalType);
   }

   R newResult()
   {
      return ROS2Message.createInstance(resultType);
   }

   static UUID toUUID(unique_identifier_msgs.UUID message)
   {
      ByteBuffer buffer = ByteBuffer.wrap(message.getUuid());
      return new UUID(buffer.getLong(), buffer.getLong());
   }

   static void toMessage(UUID uuid, unique_identifier_msgs.UUID message)
   {
      ByteBuffer.wrap(message.getUuid()).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits());
   }

   static long toNanos(builtin_interfaces.Time time)
   {
      return time.getSec() * 1_000_000_000L + Integer.toUnsignedLong(time.getNanosec());
   }

   static void toMessage(long nanos, builtin_interfaces.Time time)
   {
      time.setSec((int) (nanos / 1_000_000_000L));
      time.setNanosec((int) (nanos % 1_000_000_000L));
   }

   static long nowNanos()
   {
      Instant now = Instant.now();
      return now.getEpochSecond() * 1_000_000_000L + now.getNano();
   }
}
