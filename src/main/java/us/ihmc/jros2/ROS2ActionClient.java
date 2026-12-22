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

import action_msgs.CancelGoal;
import action_msgs.CancelGoal_Request;
import action_msgs.CancelGoal_Response;
import action_msgs.GoalStatus;
import action_msgs.GoalStatusArray;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * A ROS 2 action client compatible with {@code rclcpp_action} / {@code rcl_action} servers. Calls
 * {@code <action>/_action/send_goal}, {@code cancel_goal}, and {@code get_result}, and subscribes to
 * {@code feedback} and {@code status}.
 * <p>
 * Create with {@link ROS2Node#createActionClient(String, ROS2ActionType)}.
 */
public class ROS2ActionClient<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
{
   private final String actionName;
   private final ROS2ActionType<G, R, F> actionType;

   private final ROS2Client<?, ?> sendGoalClient;
   private final ROS2Client<CancelGoal_Request, CancelGoal_Response> cancelGoalClient;
   private final ROS2Client<?, ?> getResultClient;
   private final ROS2Subscription<?> feedbackSubscription;
   private final ROS2Subscription<GoalStatusArray> statusSubscription;

   private final Map<UUID, ROS2ClientGoalHandle<G, R, F>> goals = new ConcurrentHashMap<>();
   private volatile boolean closed;

   ROS2ActionClient(ROS2Node node, String actionName, ROS2ActionType<G, R, F> actionType)
   {
      this.actionName = actionName;
      this.actionType = actionType;

      String prefix = actionName + "/_action/";
      ROS2Subscription<?> feedbackSub = null;
      ROS2Subscription<GoalStatusArray> statusSub = null;
      ROS2Client<?, ?> sendGoalCli = null;
      ROS2Client<CancelGoal_Request, CancelGoal_Response> cancelGoalCli = null;
      ROS2Client<?, ?> getResultCli = null;
      try
      {
         feedbackSub = actionType.wire().createFeedbackSubscription(node, prefix + "feedback", this::onFeedback);
         statusSub = node.createRawTopicSubscription(new ROS2Topic<>(prefix + "status", GoalStatusArray.class, ROS2QoSProfile.ACTION_STATUS_DEFAULT),
                                                     this::onStatusAvailable,
                                                     ROS2QoSProfile.ACTION_STATUS_DEFAULT,
                                                     false);
         sendGoalCli = actionType.wire().createSendGoalClient(node, prefix + "send_goal");
         cancelGoalCli = node.createInternalClient(prefix + "cancel_goal", CancelGoal.TYPE, ROS2QoSProfile.SERVICES_DEFAULT);
         getResultCli = actionType.wire().createGetResultClient(node, prefix + "get_result");
         if (feedbackSub == null || statusSub == null || sendGoalCli == null || cancelGoalCli == null || getResultCli == null)
         {
            throw new IllegalStateException("Node closed while creating action client '" + actionName + "'");
         }
      }
      catch (RuntimeException | Error e)
      {
         closed = true;
         if (getResultCli != null)
            node.closeClientInternal(getResultCli);
         if (cancelGoalCli != null)
            node.closeClientInternal(cancelGoalCli);
         if (sendGoalCli != null)
            node.closeClientInternal(sendGoalCli);
         if (statusSub != null)
            node.closeRawSubscription(statusSub);
         if (feedbackSub != null)
            node.closeRawSubscription(feedbackSub);
         throw e;
      }

      feedbackSubscription = feedbackSub;
      statusSubscription = statusSub;
      sendGoalClient = sendGoalCli;
      cancelGoalClient = cancelGoalCli;
      getResultClient = getResultCli;
   }

   public CompletableFuture<ROS2ClientGoalHandle<G, R, F>> sendGoal(G goal)
   {
      return sendGoal(goal, null);
   }

   public CompletableFuture<ROS2ClientGoalHandle<G, R, F>> sendGoal(G goal, ROS2FeedbackCallback<G, R, F> feedbackCallback)
   {
      Objects.requireNonNull(goal, "goal must not be null");
      if (closed)
      {
         CompletableFuture<ROS2ClientGoalHandle<G, R, F>> failed = new CompletableFuture<>();
         failed.completeExceptionally(new IllegalStateException("Action client for " + actionName + " is closed"));
         return failed;
      }

      UUID goalId = UUID.randomUUID();
      ROS2ClientGoalHandle<G, R, F> handle = new ROS2ClientGoalHandle<>(this, goalId, feedbackCallback);
      // Register before sending so feedback/status arriving before the send_goal reply is not missed
      goals.put(goalId, handle);

      CompletableFuture<ROS2ActionType.SendGoalResponse> sendFuture = actionType.wire().sendGoalRequest(sendGoalClient, goalId, goal);
      return sendFuture.handle((sendGoalResponse, error) ->
      {
         if (error != null)
         {
            goals.remove(goalId);
            handle.fail(error);
            if (error instanceof RuntimeException)
            {
               throw (RuntimeException) error;
            }
            throw new RuntimeException(error);
         }
         if (!sendGoalResponse.getAccepted())
         {
            goals.remove(goalId);
            handle.complete(ROS2GoalStatus.UNKNOWN, null);
            return handle;
         }

         handle.markAccepted(ROS2ActionType.toNanos(sendGoalResponse.getStamp()));
         requestResult(handle);
         return handle;
      });
   }

   private void requestResult(ROS2ClientGoalHandle<G, R, F> handle)
   {
      CompletableFuture<ROS2ActionType.GetResultResponse<R>> response = actionType.wire().sendGetResultRequest(getResultClient, handle.getGoalId());
      response.whenComplete((getResultResponse, error) ->
      {
         goals.remove(handle.getGoalId());
         if (error != null)
         {
            handle.fail(error);
            return;
         }
         R result = actionType.newResult();
         result.set(getResultResponse.getResult());
         handle.complete(ROS2GoalStatus.fromId(getResultResponse.getStatus()), result);
      });
   }

   public CompletableFuture<CancelGoal_Response> cancelGoal(ROS2ClientGoalHandle<G, R, F> handle)
   {
      Objects.requireNonNull(handle, "goal handle must not be null");
      CancelGoal_Request request = new CancelGoal_Request();
      ROS2ActionType.toMessage(handle.getGoalId(), request.getGoalInfo().getGoalId());
      return cancelGoalClient.sendRequest(request);
   }

   public CompletableFuture<CancelGoal_Response> cancelAllGoals()
   {
      return cancelGoalClient.sendRequest(new CancelGoal_Request());
   }

   public CompletableFuture<CancelGoal_Response> cancelGoalsBefore(long stampNanos)
   {
      CancelGoal_Request request = new CancelGoal_Request();
      ROS2ActionType.toMessage(stampNanos, request.getGoalInfo().getStamp());
      return cancelGoalClient.sendRequest(request);
   }

   /**
    * @return true if an action server is matched on all three services and both feedback and status topics (matching
    *       {@code rcl_action_server_is_available})
    */
   public boolean isActionServerReady()
   {
      return !closed && sendGoalClient.isServiceAvailable() && cancelGoalClient.isServiceAvailable() && getResultClient.isServiceAvailable()
             && feedbackSubscription.getSubscriptionMatchedStatus() > 0 && statusSubscription.getSubscriptionMatchedStatus() > 0;
   }

   public boolean waitForActionServer(long timeoutMs)
   {
      if (closed)
      {
         return false;
      }
      if (timeoutMs <= 0)
      {
         return isActionServerReady();
      }

      long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
      for (ROS2Client<?, ?> client : new ROS2Client<?, ?>[] {sendGoalClient, cancelGoalClient, getResultClient})
      {
         long remainingMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
         if (!client.waitForService(remainingMs))
         {
            return false;
         }
      }
      for (ROS2Subscription<?> subscription : new ROS2Subscription<?>[] {feedbackSubscription, statusSubscription})
      {
         long remainingMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
         if (!subscription.waitForPublisher(remainingMs))
         {
            return false;
         }
      }
      return isActionServerReady();
   }

   public String getActionName()
   {
      return actionName;
   }

   public boolean isClosed()
   {
      return closed;
   }

   private void onFeedback(UUID goalId, F feedback)
   {
      ROS2ClientGoalHandle<G, R, F> handle = goals.get(goalId);
      if (handle == null)
      {
         return;
      }
      try
      {
         handle.deliverFeedback(feedback);
      }
      catch (RuntimeException e)
      {
         jros2.logError("Exception in feedback callback of action " + actionName, e);
      }
   }

   private void onStatusAvailable(ROS2MessageReader<GoalStatusArray> reader)
   {
      GoalStatusArray statusArray = new GoalStatusArray();
      if (!reader.read(statusArray))
      {
         return;
      }
      for (GoalStatus status : statusArray.getStatusList())
      {
         ROS2ClientGoalHandle<G, R, F> handle = goals.get(ROS2ActionType.toUUID(status.getGoalInfo().getGoalId()));
         if (handle != null)
         {
            handle.updateStatus(ROS2GoalStatus.fromId(status.getStatus()));
         }
      }
   }

   List<ROS2Client<?, ?>> getClients()
   {
      return Arrays.asList(sendGoalClient, cancelGoalClient, getResultClient);
   }

   List<ROS2Subscription<?>> getSubscriptions()
   {
      return Arrays.asList(feedbackSubscription, statusSubscription);
   }

   void closeResources()
   {
      closed = true;
      CancellationException cancelled = new CancellationException("Action client for " + actionName + " was closed");
      for (ROS2ClientGoalHandle<G, R, F> handle : goals.values())
      {
         handle.fail(cancelled);
      }
      goals.clear();
   }
}
