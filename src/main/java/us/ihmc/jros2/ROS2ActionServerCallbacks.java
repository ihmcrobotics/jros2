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
 * Callbacks supplied to {@link ROS2Node#createActionServer}, mirroring {@code rclcpp_action}.
 */
public interface ROS2ActionServerCallbacks<G extends ROS2Message<G>, R extends ROS2Message<R>, F extends ROS2Message<F>>
{
   /**
    * Decide whether to accept or reject a new goal. Runs on the service callback thread and should return quickly.
    */
   default ROS2GoalResponse handleGoal(UUID goalId, G goal)
   {
      return ROS2GoalResponse.ACCEPT_AND_EXECUTE;
   }

   /**
    * Decide whether to accept a cancel request for an active goal. Defaults to {@link ROS2CancelResponse#ACCEPT}.
    */
   default ROS2CancelResponse handleCancel(ROS2ServerGoalHandle<G, R, F> goalHandle)
   {
      return ROS2CancelResponse.ACCEPT;
   }

   /**
    * Execute an accepted goal. Runs on an action server worker thread, so blocking work is safe here.
    */
   void handleAccepted(ROS2ServerGoalHandle<G, R, F> goalHandle);
}
