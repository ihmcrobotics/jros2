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

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Parsed representation of a ROS 2 action (.action): its goal, result, feedback, and the five ROS 2 derived
 * action messages ({@code _SendGoal_Request}, {@code _SendGoal_Response}, {@code _GetResult_Request},
 * {@code _GetResult_Response}, and {@code _FeedbackMessage}).
 */
public class ActionContext
{
   private final String schema;
   private final ActionSectionContext goalContext;
   private final ActionSectionContext resultContext;
   private final ActionSectionContext feedbackContext;
   private final ActionSectionContext sendGoalRequestContext;
   private final ActionSectionContext sendGoalResponseContext;
   private final ActionSectionContext getResultRequestContext;
   private final ActionSectionContext getResultResponseContext;
   private final ActionSectionContext feedbackMessageContext;
   private String sendGoalServiceTypeHash;
   private String getResultServiceTypeHash;

   protected ActionContext(String schema,
                           ActionSectionContext goalContext,
                           ActionSectionContext resultContext,
                           ActionSectionContext feedbackContext,
                           ActionSectionContext sendGoalRequestContext,
                           ActionSectionContext sendGoalResponseContext,
                           ActionSectionContext getResultRequestContext,
                           ActionSectionContext getResultResponseContext,
                           ActionSectionContext feedbackMessageContext)
   {
      this.schema = schema;
      this.goalContext = goalContext;
      this.resultContext = resultContext;
      this.feedbackContext = feedbackContext;
      this.sendGoalRequestContext = sendGoalRequestContext;
      this.sendGoalResponseContext = sendGoalResponseContext;
      this.getResultRequestContext = getResultRequestContext;
      this.getResultResponseContext = getResultResponseContext;
      this.feedbackMessageContext = feedbackMessageContext;
   }

   public String getSchema()
   {
      return schema;
   }

   public ActionSectionContext getGoalContext()
   {
      return goalContext;
   }

   public ActionSectionContext getResultContext()
   {
      return resultContext;
   }

   public ActionSectionContext getFeedbackContext()
   {
      return feedbackContext;
   }

   public ActionSectionContext getSendGoalRequestContext()
   {
      return sendGoalRequestContext;
   }

   public ActionSectionContext getSendGoalResponseContext()
   {
      return sendGoalResponseContext;
   }

   public ActionSectionContext getGetResultRequestContext()
   {
      return getResultRequestContext;
   }

   public ActionSectionContext getGetResultResponseContext()
   {
      return getResultResponseContext;
   }

   public ActionSectionContext getFeedbackMessageContext()
   {
      return feedbackMessageContext;
   }

   public List<ActionSectionContext> getAllContexts()
   {
      return Collections.unmodifiableList(Arrays.asList(goalContext,
                                                        resultContext,
                                                        feedbackContext,
                                                        sendGoalRequestContext,
                                                        sendGoalResponseContext,
                                                        getResultRequestContext,
                                                        getResultResponseContext,
                                                        feedbackMessageContext));
   }

   public String getPackageName()
   {
      return goalContext.getPackageName();
   }

   public String getActionName()
   {
      return goalContext.getActionName();
   }

   public String getSendGoalRosServiceName()
   {
      return getPackageName() + "/action/" + getActionName() + "_SendGoal";
   }

   public String getGetResultRosServiceName()
   {
      return getPackageName() + "/action/" + getActionName() + "_GetResult";
   }

   public String getSendGoalServiceTypeHash()
   {
      return sendGoalServiceTypeHash;
   }

   public void setSendGoalServiceTypeHash(String hash)
   {
      sendGoalServiceTypeHash = hash;
      sendGoalRequestContext.setServiceTypeHash(hash);
      sendGoalResponseContext.setServiceTypeHash(hash);
   }

   public String getGetResultServiceTypeHash()
   {
      return getResultServiceTypeHash;
   }

   public void setGetResultServiceTypeHash(String hash)
   {
      getResultServiceTypeHash = hash;
      getResultRequestContext.setServiceTypeHash(hash);
      getResultResponseContext.setServiceTypeHash(hash);
   }
}
