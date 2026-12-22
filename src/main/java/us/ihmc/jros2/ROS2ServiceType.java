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
 * Type descriptor for a ROS 2 service: pairs its request and response {@link ROS2Message} classes and optional RIHS01
 * service type hash (advertised as {@code sertypehash} in ROS 2 Kilted and later).
 * <p>
 * Generated service descriptors expose a constant {@code TYPE} (for example {@code example_interfaces.AddTwoInts.TYPE}).
 */
public final class ROS2ServiceType<Req extends ROS2Message<Req>, Res extends ROS2Message<Res>>
{
   private final Class<Req> requestType;
   private final Class<Res> responseType;
   private final String serviceTypeHash;

   public ROS2ServiceType(Class<Req> requestType, Class<Res> responseType)
   {
      this(requestType, responseType, ROS2Message.getServiceTypeHashFromMessageClass(requestType));
   }

   public ROS2ServiceType(Class<Req> requestType, Class<Res> responseType, String serviceTypeHash)
   {
      this.requestType = Objects.requireNonNull(requestType, "requestType must not be null");
      this.responseType = Objects.requireNonNull(responseType, "responseType must not be null");
      this.serviceTypeHash = serviceTypeHash;
   }

   public Class<Req> getRequestType()
   {
      return requestType;
   }

   public Class<Res> getResponseType()
   {
      return responseType;
   }

   /**
    * @return the RIHS01 service type hash, or null if unknown
    */
   public String getServiceTypeHash()
   {
      return serviceTypeHash;
   }
}
