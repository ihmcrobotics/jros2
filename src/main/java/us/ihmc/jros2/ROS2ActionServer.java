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
import action_msgs.GoalInfo;
import action_msgs.GoalStatus;
import action_msgs.GoalStatusArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A ROS 2 action server compatible with {@code rclcpp_action} / {@code rcl_action} clients. Exposes
 * {@code <action>/_action/send_goal}, {@code cancel_goal}, {@code get_result}, {@code feedback}, and {@code status}.
 * <p>
 * Create with {@link ROS2Node#createActionServer(String, ROS2ActionType, ROS2ActionServerCallbacks)}.
 */
public class ROS2ActionServer<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
{
   /** Default retention window for finished goals (10 seconds, matching {@code rcl_action}). */
   public static final long DEFAULT_RESULT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);

   private final String actionName;
   private final ROS2ActionType<G, R, F> actionType;
   private final ROS2ActionServerCallbacks<G, R, F> callbacks;
   private final ExecutorService executor;

   private final ROS2Service<?, ?> sendGoalService;
   private final ROS2Service<CancelGoal_Request, CancelGoal_Response> cancelGoalService;
   private final ROS2Service<?, ?> getResultService;
   private final ROS2Publisher<?> feedbackPublisher;
   private final ROS2Publisher<GoalStatusArray> statusPublisher;

   /** Goals by id in acceptance order. Guarded by this. */
   private final Map<UUID, ROS2ServerGoalHandle<G, R, F>> goals = new LinkedHashMap<>();
   /** Deferred get_result requests waiting for their goal to terminate. Guarded by this. */
   private final Map<UUID, List<SampleIdentity>> pendingResultRequests = new LinkedHashMap<>();
   private volatile long resultTimeoutNanos = DEFAULT_RESULT_TIMEOUT_NANOS;
   private volatile boolean closed;

   ROS2ActionServer(ROS2Node node, String actionName, ROS2ActionType<G, R, F> actionType, ROS2ActionServerCallbacks<G, R, F> callbacks)
   {
      this.actionName = actionName;
      this.actionType = actionType;
      this.callbacks = Objects.requireNonNull(callbacks, "callbacks must not be null");

      AtomicInteger threadCount = new AtomicInteger();
      executor = Executors.newCachedThreadPool(runnable ->
      {
         Thread thread = new Thread(runnable, "ROS2ActionServer" + actionName + "-" + threadCount.incrementAndGet());
         thread.setDaemon(true);
         return thread;
      });

      String prefix = actionName + "/_action/";
      ROS2Publisher<?> feedbackPub = null;
      ROS2Publisher<GoalStatusArray> statusPub = null;
      ROS2Service<?, ?> sendGoalSvc = null;
      ROS2Service<CancelGoal_Request, CancelGoal_Response> cancelGoalSvc = null;
      ROS2Service<?, ?> getResultSvc = null;
      try
      {
         feedbackPub = actionType.wire().createFeedbackPublisher(node, prefix + "feedback");
         statusPub = node.createRawTopicPublisher(new ROS2Topic<>(prefix + "status", GoalStatusArray.class, ROS2QoSProfile.ACTION_STATUS_DEFAULT),
                                                  ROS2QoSProfile.ACTION_STATUS_DEFAULT,
                                                  false);
         sendGoalSvc = actionType.wire().createSendGoalService(node, prefix + "send_goal", this::handleSendGoal);
         cancelGoalSvc = node.createInternalService(prefix + "cancel_goal", CancelGoal.TYPE, this::handleCancelGoal, null, ROS2QoSProfile.SERVICES_DEFAULT);
         getResultSvc = actionType.wire().createGetResultService(node, prefix + "get_result", this::handleGetResult);
         if (feedbackPub == null || statusPub == null || sendGoalSvc == null || cancelGoalSvc == null || getResultSvc == null)
         {
            throw new IllegalStateException("Node closed while creating action server '" + actionName + "'");
         }
      }
      catch (RuntimeException | Error e)
      {
         closed = true;
         executor.shutdownNow();
         if (getResultSvc != null)
            node.closeServiceInternal(getResultSvc);
         if (cancelGoalSvc != null)
            node.closeServiceInternal(cancelGoalSvc);
         if (sendGoalSvc != null)
            node.closeServiceInternal(sendGoalSvc);
         if (statusPub != null)
            node.closeRawPublisher(statusPub);
         if (feedbackPub != null)
            node.closeRawPublisher(feedbackPub);
         throw e;
      }

      feedbackPublisher = feedbackPub;
      statusPublisher = statusPub;
      sendGoalService = sendGoalSvc;
      cancelGoalService = cancelGoalSvc;
      getResultService = getResultSvc;
   }

   private void handleSendGoal(ROS2ActionType.SendGoalRequest<G> request, ROS2ActionType.SendGoalResponse response)
   {
      UUID goalId = ROS2ActionType.toUUID(request.getGoalId());
      G goal = actionType.newGoal();
      goal.set(request.getGoal());
      long nowNanos = ROS2ActionType.nowNanos();

      synchronized (this)
      {
         if (closed || goals.containsKey(goalId))
         {
            response.setAccepted(false);
            return;
         }
      }

      ROS2GoalResponse decision;
      try
      {
         decision = callbacks.handleGoal(goalId, goal);
      }
      catch (RuntimeException e)
      {
         jros2.logError("Exception in handleGoal of action " + actionName + ", rejecting goal", e);
         decision = ROS2GoalResponse.REJECT;
      }

      if (decision == null || decision == ROS2GoalResponse.REJECT)
      {
         response.setAccepted(false);
         return;
      }

      ROS2GoalStatus initialStatus = decision == ROS2GoalResponse.ACCEPT_AND_EXECUTE ? ROS2GoalStatus.EXECUTING : ROS2GoalStatus.ACCEPTED;
      ROS2ServerGoalHandle<G, R, F> handle = new ROS2ServerGoalHandle<>(this, goalId, goal, nowNanos, initialStatus);
      GoalStatusArray statusSnapshot;
      synchronized (this)
      {
         if (closed || goals.containsKey(goalId))
         {
            response.setAccepted(false);
            return;
         }
         goals.put(goalId, handle);
         statusSnapshot = buildStatusSnapshot();
      }

      publishStatusSnapshot(statusSnapshot);

      response.setAccepted(true);
      ROS2ActionType.toMessage(nowNanos, response.getStamp());

      executor.execute(() ->
      {
         try
         {
            callbacks.handleAccepted(handle);
         }
         catch (Throwable t)
         {
            jros2.logError("Exception in handleAccepted of action " + actionName + " for goal " + goalId, t);
         }
      });
   }

   /**
    * Mirrors {@code rcl_action_process_cancel_request} goal selection and return codes, then offers each candidate to
    * {@link ROS2ActionServerCallbacks#handleCancel}.
    */
   private void handleCancelGoal(CancelGoal_Request request, CancelGoal_Response response)
   {
      UUID requestedId = ROS2ActionType.toUUID(request.getGoalInfo().getGoalId());
      long requestedNanos = ROS2ActionType.toNanos(request.getGoalInfo().getStamp());
      boolean zeroId = requestedId.getMostSignificantBits() == 0L && requestedId.getLeastSignificantBits() == 0L;

      List<ROS2ServerGoalHandle<G, R, F>> candidates = new ArrayList<>();
      synchronized (this)
      {
         expireGoals();
         if (!zeroId && requestedNanos == 0L)
         {
            ROS2ServerGoalHandle<G, R, F> handle = goals.get(requestedId);
            if (handle == null)
            {
               response.setReturnCode(CancelGoal_Response.ERROR_UNKNOWN_GOAL_ID);
               return;
            }
            if (handle.status.isTerminal())
            {
               response.setReturnCode(CancelGoal_Response.ERROR_GOAL_TERMINATED);
               return;
            }
            candidates.add(handle);
         }
         else
         {
            long limitNanos = zeroId && requestedNanos == 0L ? Long.MAX_VALUE : requestedNanos;
            for (ROS2ServerGoalHandle<G, R, F> handle : goals.values())
            {
               if (!handle.status.isTerminal() && (handle.getAcceptedTimeNanos() <= limitNanos || handle.getGoalId().equals(requestedId)))
               {
                  candidates.add(handle);
               }
            }
         }
      }

      response.setReturnCode(CancelGoal_Response.ERROR_NONE);
      boolean anyAccepted = false;
      boolean statusChanged = false;
      for (ROS2ServerGoalHandle<G, R, F> handle : candidates)
      {
         ROS2CancelResponse decision;
         try
         {
            decision = callbacks.handleCancel(handle);
         }
         catch (RuntimeException e)
         {
            jros2.logError("Exception in handleCancel of action " + actionName + ", rejecting", e);
            decision = ROS2CancelResponse.REJECT;
         }

         if (decision == ROS2CancelResponse.ACCEPT)
         {
            synchronized (this)
            {
               if (handle.status.isTerminal())
               {
                  continue; // Finished meanwhile
               }
               if (handle.status != ROS2GoalStatus.CANCELING)
               {
                  handle.status = ROS2GoalStatus.CANCELING;
                  statusChanged = true;
               }
            }
            anyAccepted = true;
            GoalInfo info = response.getGoalsCanceling().add();
            ROS2ActionType.toMessage(handle.getGoalId(), info.getGoalId());
            ROS2ActionType.toMessage(handle.getAcceptedTimeNanos(), info.getStamp());
         }
      }

      if (!candidates.isEmpty() && !anyAccepted)
      {
         response.setReturnCode(CancelGoal_Response.ERROR_REJECTED);
      }
      if (statusChanged)
      {
         GoalStatusArray statusSnapshot;
         synchronized (this)
         {
            statusSnapshot = buildStatusSnapshot();
         }
         publishStatusSnapshot(statusSnapshot);
      }
   }

   private void handleGetResult(ROS2ActionType.GetResultRequest request, SampleIdentity requestId)
   {
      UUID goalId = ROS2ActionType.toUUID(request.getGoalId());
      ROS2GoalStatus replyStatus;
      R replyResult = null;
      SampleIdentity requestIdCopy = new SampleIdentity();
      requestIdCopy.set(requestId);

      synchronized (this)
      {
         expireGoals();
         ROS2ServerGoalHandle<G, R, F> handle = goals.get(goalId);
         if (handle != null && !handle.status.isTerminal())
         {
            pendingResultRequests.computeIfAbsent(goalId, id -> new ArrayList<>()).add(requestIdCopy);
            return;
         }
         if (handle != null)
         {
            replyStatus = handle.status;
            replyResult = handle.result;
         }
         else
         {
            replyStatus = ROS2GoalStatus.UNKNOWN;
         }
      }

      actionType.wire().sendGetResultResponse(getResultService, requestIdCopy, replyStatus, replyResult);
   }

   synchronized ROS2GoalStatus getStatus(ROS2ServerGoalHandle<G, R, F> handle)
   {
      return handle.status;
   }

   void transition(ROS2ServerGoalHandle<G, R, F> handle, ROS2GoalStatus target, R result)
   {
      List<SampleIdentity> waiting = null;
      R storedResult = null;
      GoalStatusArray statusSnapshot;

      synchronized (this)
      {
         ROS2GoalStatus current = handle.status;
         boolean allowed = false;
         switch (target)
         {
            case EXECUTING:
               allowed = current == ROS2GoalStatus.ACCEPTED;
               break;
            case SUCCEEDED:
            case ABORTED:
               allowed = current == ROS2GoalStatus.EXECUTING || current == ROS2GoalStatus.CANCELING;
               break;
            case CANCELED:
               allowed = current == ROS2GoalStatus.CANCELING;
               break;
            default:
               break;
         }
         if (!allowed)
         {
            throw new IllegalStateException("Goal " + handle.getGoalId() + " cannot transition from " + current + " to " + target);
         }

         handle.status = target;
         if (target.isTerminal())
         {
            storedResult = actionType.newResult();
            if (result != null)
            {
               storedResult.set(result);
            }
            handle.result = storedResult;
            handle.terminalNanos = System.nanoTime();
            waiting = pendingResultRequests.remove(handle.getGoalId());
         }
         statusSnapshot = buildStatusSnapshot();
      }

      publishStatusSnapshot(statusSnapshot);

      if (waiting != null)
      {
         for (SampleIdentity requestId : waiting)
         {
            actionType.wire().sendGetResultResponse(getResultService, requestId, target, storedResult);
         }
      }
   }

   void publishFeedback(ROS2ServerGoalHandle<G, R, F> handle, F feedback)
   {
      if (closed || !handle.getStatus().isActive())
      {
         return;
      }
      actionType.wire().publishFeedback(feedbackPublisher, handle.getGoalId(), feedback);
   }

   private GoalStatusArray buildStatusSnapshot()
   {
      if (closed)
      {
         return null;
      }
      expireGoals();
      GoalStatusArray statusArray = new GoalStatusArray();
      for (ROS2ServerGoalHandle<G, R, F> handle : goals.values())
      {
         GoalStatus status = statusArray.getStatusList().add();
         ROS2ActionType.toMessage(handle.getGoalId(), status.getGoalInfo().getGoalId());
         ROS2ActionType.toMessage(handle.getAcceptedTimeNanos(), status.getGoalInfo().getStamp());
         status.setStatus(handle.status.getId());
      }
      return statusArray;
   }

   private void publishStatusSnapshot(GoalStatusArray statusArray)
   {
      if (statusArray != null && !closed)
      {
         statusPublisher.publish(statusArray);
      }
   }

   private void expireGoals()
   {
      long now = System.nanoTime();
      Iterator<ROS2ServerGoalHandle<G, R, F>> iterator = goals.values().iterator();
      while (iterator.hasNext())
      {
         ROS2ServerGoalHandle<G, R, F> handle = iterator.next();
         if (handle.status.isTerminal() && now - handle.terminalNanos >= resultTimeoutNanos)
         {
            iterator.remove();
         }
      }
   }

   public synchronized List<ROS2ServerGoalHandle<G, R, F>> getGoals()
   {
      expireGoals();
      return new ArrayList<>(goals.values());
   }

   public void setResultTimeout(long timeout, TimeUnit unit)
   {
      if (timeout < 0)
      {
         throw new IllegalArgumentException("Result timeout must not be negative: " + timeout);
      }
      resultTimeoutNanos = Objects.requireNonNull(unit, "unit must not be null").toNanos(timeout);
   }

   public String getActionName()
   {
      return actionName;
   }

   public boolean isClosed()
   {
      return closed;
   }

   List<ROS2Service<?, ?>> getServices()
   {
      return Arrays.asList(sendGoalService, cancelGoalService, getResultService);
   }

   List<ROS2Publisher<?>> getPublishers()
   {
      return Arrays.asList(feedbackPublisher, statusPublisher);
   }

   void closeResources()
   {
      synchronized (this)
      {
         closed = true;
         pendingResultRequests.clear();
      }
      executor.shutdownNow();
   }
}
