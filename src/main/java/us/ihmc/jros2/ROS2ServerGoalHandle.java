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

import java.util.UUID;

/**
 * Server-side handle for an accepted ROS 2 action goal. Thread-safe.
 */
public final class ROS2ServerGoalHandle<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
{
   private final ROS2ActionServer<G, R, F> server;
   private final UUID goalId;
   private final G goal;
   private final long acceptedNanos;

   // Guarded by server
   ROS2GoalStatus status;
   R result;
   long terminalNanos;

   ROS2ServerGoalHandle(ROS2ActionServer<G, R, F> server, UUID goalId, G goal, long acceptedNanos, ROS2GoalStatus status)
   {
      this.server = server;
      this.goalId = goalId;
      this.goal = goal;
      this.acceptedNanos = acceptedNanos;
      this.status = status;
   }

   public UUID getGoalId()
   {
      return goalId;
   }

   public G getGoal()
   {
      return goal;
   }

   public long getAcceptedTimeNanos()
   {
      return acceptedNanos;
   }

   public ROS2GoalStatus getStatus()
   {
      return server.getStatus(this);
   }

   public boolean isActive()
   {
      return getStatus().isActive();
   }

   public boolean isExecuting()
   {
      return getStatus() == ROS2GoalStatus.EXECUTING;
   }

   public boolean isCanceling()
   {
      return getStatus() == ROS2GoalStatus.CANCELING;
   }

   /** Transitions a goal accepted with {@link ROS2GoalResponse#ACCEPT_AND_DEFER} from ACCEPTED to EXECUTING. */
   public void execute()
   {
      server.transition(this, ROS2GoalStatus.EXECUTING, null);
   }

   /** Publishes feedback for this goal (no-op once the goal has reached a terminal state). */
   public void publishFeedback(F feedback)
   {
      server.publishFeedback(this, feedback);
   }

   /** Finishes the goal as {@link ROS2GoalStatus#SUCCEEDED}. */
   public void succeed(R result)
   {
      server.transition(this, ROS2GoalStatus.SUCCEEDED, result);
   }

   /** Finishes the goal as {@link ROS2GoalStatus#ABORTED}. */
   public void abort(R result)
   {
      server.transition(this, ROS2GoalStatus.ABORTED, result);
   }

   /** Finishes a canceling goal as {@link ROS2GoalStatus#CANCELED}. */
   public void canceled(R result)
   {
      server.transition(this, ROS2GoalStatus.CANCELED, result);
   }

   @Override
   public String toString()
   {
      return "ROS2ServerGoalHandle{goalId=" + goalId + ", status=" + getStatus() + "}";
   }
}
