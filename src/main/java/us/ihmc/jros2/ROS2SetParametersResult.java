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
 * Outcome of setting one or more ROS 2 parameters, mirroring {@code rcl_interfaces/msg/SetParametersResult}.
 */
public final class ROS2SetParametersResult
{
   public static final ROS2SetParametersResult SUCCESS = new ROS2SetParametersResult(true, "");

   private final boolean successful;
   private final String reason;

   public ROS2SetParametersResult(boolean successful, String reason)
   {
      this.successful = successful;
      this.reason = reason == null ? "" : reason;
   }

   public static ROS2SetParametersResult failure(String reason)
   {
      return new ROS2SetParametersResult(false, reason);
   }

   public boolean isSuccessful()
   {
      return successful;
   }

   public String getReason()
   {
      return reason;
   }

   @Override
   public boolean equals(Object obj)
   {
      if (this == obj)
      {
         return true;
      }
      if (!(obj instanceof ROS2SetParametersResult))
      {
         return false;
      }
      ROS2SetParametersResult other = (ROS2SetParametersResult) obj;
      return successful == other.successful && reason.equals(other.reason);
   }

   @Override
   public int hashCode()
   {
      return Objects.hash(successful, reason);
   }

   @Override
   public String toString()
   {
      return successful ? "ROS2SetParametersResult{successful=true}" : "ROS2SetParametersResult{successful=false, reason='" + reason + "'}";
   }
}
