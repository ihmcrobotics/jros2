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
package us.ihmc.jros2.parser;

/**
 * The request or response message of a ROS 2 service (.srv).
 */
public class SrvSectionContext extends MsgContext
{
   public static final String REQUEST_SUFFIX = "_Request";
   public static final String RESPONSE_SUFFIX = "_Response";

   private final String serviceName;
   private final String suffix;

   protected SrvSectionContext(String schema, String packageResourceName, String suffix)
   {
      super(schema);
      this.suffix = suffix;
      setPackageResourceName(packageResourceName);
      serviceName = getResourceName().split("\\.")[0];
      setJavaClassName(serviceName + suffix);
      setServiceSection(true);
   }

   public String getServiceName()
   {
      return serviceName;
   }

   public String getSuffix()
   {
      return suffix;
   }

   @Override
   public String getRosTypeName()
   {
      return getPackageName() + "/srv/" + serviceName + suffix;
   }

   @Override
   public String getDDSName()
   {
      return getPackageName() + "::srv::dds_::" + serviceName + suffix + "_";
   }
}
