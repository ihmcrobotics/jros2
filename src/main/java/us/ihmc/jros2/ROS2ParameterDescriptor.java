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
 * Immutable metadata for a declared ROS 2 parameter, mirroring {@code rcl_interfaces/msg/ParameterDescriptor}.
 */
public final class ROS2ParameterDescriptor
{
   public static final ROS2ParameterDescriptor DEFAULT = new ROS2ParameterDescriptor("", "", false, false);

   private final String description;
   private final String additionalConstraints;
   private final boolean readOnly;
   private final boolean dynamicTyping;

   public ROS2ParameterDescriptor(String description, boolean readOnly, boolean dynamicTyping)
   {
      this(description, "", readOnly, dynamicTyping);
   }

   public ROS2ParameterDescriptor(String description, String additionalConstraints, boolean readOnly, boolean dynamicTyping)
   {
      this.description = description == null ? "" : description;
      this.additionalConstraints = additionalConstraints == null ? "" : additionalConstraints;
      this.readOnly = readOnly;
      this.dynamicTyping = dynamicTyping;
   }

   public String getDescription()
   {
      return description;
   }

   public String getAdditionalConstraints()
   {
      return additionalConstraints;
   }

   public boolean isReadOnly()
   {
      return readOnly;
   }

   public boolean isDynamicTyping()
   {
      return dynamicTyping;
   }

   public ROS2ParameterDescriptor withDescription(String description)
   {
      return new ROS2ParameterDescriptor(description, additionalConstraints, readOnly, dynamicTyping);
   }

   public ROS2ParameterDescriptor withAdditionalConstraints(String additionalConstraints)
   {
      return new ROS2ParameterDescriptor(description, additionalConstraints, readOnly, dynamicTyping);
   }

   public ROS2ParameterDescriptor withReadOnly(boolean readOnly)
   {
      return new ROS2ParameterDescriptor(description, additionalConstraints, readOnly, dynamicTyping);
   }

   public ROS2ParameterDescriptor withDynamicTyping(boolean dynamicTyping)
   {
      return new ROS2ParameterDescriptor(description, additionalConstraints, readOnly, dynamicTyping);
   }

   @Override
   public boolean equals(Object obj)
   {
      if (this == obj)
      {
         return true;
      }
      if (!(obj instanceof ROS2ParameterDescriptor))
      {
         return false;
      }
      ROS2ParameterDescriptor other = (ROS2ParameterDescriptor) obj;
      return readOnly == other.readOnly && dynamicTyping == other.dynamicTyping && description.equals(other.description)
             && additionalConstraints.equals(other.additionalConstraints);
   }

   @Override
   public int hashCode()
   {
      return Objects.hash(description, additionalConstraints, readOnly, dynamicTyping);
   }

   @Override
   public String toString()
   {
      return "ROS2ParameterDescriptor{description='" + description + "', additionalConstraints='" + additionalConstraints + "', readOnly=" + readOnly
             + ", dynamicTyping=" + dynamicTyping + "}";
   }
}
