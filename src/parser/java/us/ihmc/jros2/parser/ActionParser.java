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

import us.ihmc.jros2.parser.field.InterfaceFieldParsingException;

import java.util.List;

/**
 * Parses ROS 2 action (.action) definitions into an {@link ActionContext}, deriving the standard ROS 2
 * {@code _SendGoal}, {@code _GetResult}, and {@code _FeedbackMessage} message definitions.
 */
public final class ActionParser
{
   private ActionParser()
   {
   }

   /**
    * Parses a ROS 2 action (.action) schema with goal, result, and feedback sections separated by two {@code ---} lines.
    *
    * @param schema              contents of the .action file
    * @param packageResourceName e.g. {@code example_interfaces/Fibonacci.action}
    * @return the parsed action context with all eight message definitions
    * @throws IllegalArgumentException       if the schema does not contain exactly two {@code ---} separators
    * @throws InterfaceFieldParsingException if any field cannot be parsed
    */
   public static ActionContext parseAction(String schema, String packageResourceName) throws InterfaceFieldParsingException
   {
      List<String> sections = SrvParser.splitSections(schema, 3, packageResourceName);

      ActionSectionContext goal = parseSection(sections.get(0), packageResourceName, ActionSectionContext.GOAL_SUFFIX);
      ActionSectionContext result = parseSection(sections.get(1), packageResourceName, ActionSectionContext.RESULT_SUFFIX);
      ActionSectionContext feedback = parseSection(sections.get(2), packageResourceName, ActionSectionContext.FEEDBACK_SUFFIX);

      String actionName = goal.getActionName();

      ActionSectionContext sendGoalRequest = parseSection("unique_identifier_msgs/UUID goal_id\n" + actionName + ActionSectionContext.GOAL_SUFFIX + " goal",
                                                          packageResourceName,
                                                          ActionSectionContext.SEND_GOAL_REQUEST_SUFFIX);
      sendGoalRequest.setServiceSection(true);
      sendGoalRequest.setExtraImplements("us.ihmc.jros2.ROS2ActionType.SendGoalRequest<" + goal.getJavaClassName() + ">");

      ActionSectionContext sendGoalResponse = parseSection("bool accepted\nbuiltin_interfaces/Time stamp",
                                                           packageResourceName,
                                                           ActionSectionContext.SEND_GOAL_RESPONSE_SUFFIX);
      sendGoalResponse.setServiceSection(true);
      sendGoalResponse.setExtraImplements("us.ihmc.jros2.ROS2ActionType.SendGoalResponse");

      ActionSectionContext getResultRequest = parseSection("unique_identifier_msgs/UUID goal_id",
                                                           packageResourceName,
                                                           ActionSectionContext.GET_RESULT_REQUEST_SUFFIX);
      getResultRequest.setServiceSection(true);
      getResultRequest.setExtraImplements("us.ihmc.jros2.ROS2ActionType.GetResultRequest");

      ActionSectionContext getResultResponse = parseSection("int8 status\n" + actionName + ActionSectionContext.RESULT_SUFFIX + " result",
                                                            packageResourceName,
                                                            ActionSectionContext.GET_RESULT_RESPONSE_SUFFIX);
      getResultResponse.setServiceSection(true);
      getResultResponse.setExtraImplements("us.ihmc.jros2.ROS2ActionType.GetResultResponse<" + result.getJavaClassName() + ">");

      ActionSectionContext feedbackMessage = parseSection("unique_identifier_msgs/UUID goal_id\n" + actionName + ActionSectionContext.FEEDBACK_SUFFIX + " feedback",
                                                          packageResourceName,
                                                          ActionSectionContext.FEEDBACK_MESSAGE_SUFFIX);
      feedbackMessage.setExtraImplements("us.ihmc.jros2.ROS2ActionType.FeedbackMessage<" + feedback.getJavaClassName() + ">");

      return new ActionContext(schema, goal, result, feedback, sendGoalRequest, sendGoalResponse, getResultRequest, getResultResponse, feedbackMessage);
   }

   private static ActionSectionContext parseSection(String section, String packageResourceName, String suffix) throws InterfaceFieldParsingException
   {
      ActionSectionContext context = new ActionSectionContext(section, packageResourceName, suffix);
      MsgParser.parseFields(context, section);
      return context;
   }
}
