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

import java.util.Objects;

/**
 * Terminal outcome of a ROS 2 action goal: its final {@link ROS2GoalStatus} and result message (null if rejected).
 */
public final class ROS2ActionResult<R extends ROS2Message<R>>
{
   private final ROS2GoalStatus status;
   private final R result;

   public ROS2ActionResult(ROS2GoalStatus status, R result)
   {
      this.status = Objects.requireNonNull(status, "status must not be null");
      this.result = result;
   }

   public ROS2GoalStatus getStatus()
   {
      return status;
   }

   public R getResult()
   {
      return result;
   }

   @Override
   public String toString()
   {
      return "ROS2ActionResult{status=" + status + ", result=" + result + "}";
   }
}
