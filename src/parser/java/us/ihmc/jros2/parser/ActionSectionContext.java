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
 * One of the eight messages derived from a ROS 2 action (.action): {@code _Goal}, {@code _Result}, {@code _Feedback},
 * {@code _SendGoal_Request}, {@code _SendGoal_Response}, {@code _GetResult_Request}, {@code _GetResult_Response},
 * and {@code _FeedbackMessage}.
 */
public class ActionSectionContext extends MsgContext
{
   public static final String GOAL_SUFFIX = "_Goal";
   public static final String RESULT_SUFFIX = "_Result";
   public static final String FEEDBACK_SUFFIX = "_Feedback";
   public static final String SEND_GOAL_REQUEST_SUFFIX = "_SendGoal_Request";
   public static final String SEND_GOAL_RESPONSE_SUFFIX = "_SendGoal_Response";
   public static final String GET_RESULT_REQUEST_SUFFIX = "_GetResult_Request";
   public static final String GET_RESULT_RESPONSE_SUFFIX = "_GetResult_Response";
   public static final String FEEDBACK_MESSAGE_SUFFIX = "_FeedbackMessage";

   private final String actionName;
   private final String suffix;

   protected ActionSectionContext(String schema, String packageResourceName, String suffix)
   {
      super(schema);
      this.suffix = suffix;
      setPackageResourceName(packageResourceName);
      actionName = getResourceName().split("\\.")[0];
      setJavaClassName(actionName + suffix);
   }

   public String getActionName()
   {
      return actionName;
   }

   public String getSuffix()
   {
      return suffix;
   }

   @Override
   public String getRosTypeName()
   {
      return getPackageName() + "/action/" + actionName + suffix;
   }

   @Override
   public String resolveNestedRosTypeName(String fieldType)
   {
      if (fieldType.equals(actionName + GOAL_SUFFIX) || fieldType.equals(actionName + RESULT_SUFFIX) || fieldType.equals(actionName + FEEDBACK_SUFFIX))
      {
         return getPackageName() + "/action/" + fieldType;
      }
      return super.resolveNestedRosTypeName(fieldType);
   }

   @Override
   public String getDDSName()
   {
      return getPackageName() + "::action::dds_::" + actionName + suffix + "_";
   }
}
