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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import us.ihmc.jros2.generator.jros2InterfaceGenerator;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class SrvAndActionParserTest
{
   @Test
   public void testParseSrv() throws Exception
   {
      SrvContext srv = SrvParser.parseSrv("int64 a\nint64 b\n---\nint64 sum\n", "example_interfaces/AddTwoInts.srv");
      assertEquals("example_interfaces", srv.getPackageName());
      assertEquals("AddTwoInts", srv.getServiceName());
      assertEquals("example_interfaces/srv/AddTwoInts", srv.getRosTypeName());
      assertEquals("AddTwoInts_Request", srv.getRequestContext().getJavaClassName());
      assertEquals("example_interfaces::srv::dds_::AddTwoInts_Request_", srv.getRequestContext().getDDSName());
      assertEquals("example_interfaces/srv/AddTwoInts_Request", srv.getRequestContext().getRosTypeName());
      assertEquals(2, srv.getRequestContext().getFields().size());
      assertTrue(srv.getRequestContext().isServiceSection());

      assertEquals("AddTwoInts_Response", srv.getResponseContext().getJavaClassName());
      assertEquals("example_interfaces::srv::dds_::AddTwoInts_Response_", srv.getResponseContext().getDDSName());
      assertEquals("example_interfaces/srv/AddTwoInts_Response", srv.getResponseContext().getRosTypeName());
      assertEquals(1, srv.getResponseContext().getFields().size());
      assertTrue(srv.getResponseContext().isServiceSection());
   }

   @Test
   public void testParseEmptySrv() throws Exception
   {
      SrvContext srv = SrvParser.parseSrv("---\n", "std_srvs/Empty.srv");
      assertTrue(srv.getRequestContext().isEmptyStructure());
      assertTrue(srv.getResponseContext().isEmptyStructure());
   }

   @Test
   public void testSrvSeparatorValidation()
   {
      assertThrows(IllegalArgumentException.class, () -> SrvParser.parseSrv("int64 a\n", "pkg/Bad.srv"));
      assertThrows(IllegalArgumentException.class, () -> SrvParser.parseSrv("int64 a\n---\nint64 b\n---\nint64 c\n", "pkg/Bad.srv"));
   }

   @Test
   public void testParseAction() throws Exception
   {
      ActionContext action = ActionParser.parseAction("int32 order\n---\nint32[] sequence\n---\nint32[] sequence\n", "example_interfaces/Fibonacci.action");
      assertEquals("example_interfaces", action.getPackageName());
      assertEquals("Fibonacci", action.getActionName());
      assertEquals(8, action.getAllContexts().size());

      assertEquals("Fibonacci_Goal", action.getGoalContext().getJavaClassName());
      assertEquals("example_interfaces::action::dds_::Fibonacci_Goal_", action.getGoalContext().getDDSName());
      assertEquals("example_interfaces/action/Fibonacci_Goal", action.getGoalContext().getRosTypeName());

      assertEquals("example_interfaces::action::dds_::Fibonacci_SendGoal_Request_", action.getSendGoalRequestContext().getDDSName());
      assertTrue(action.getSendGoalRequestContext().isServiceSection());
      assertEquals("example_interfaces/action/Fibonacci_Goal", action.getSendGoalRequestContext().resolveNestedRosTypeName("Fibonacci_Goal"));
      assertEquals("unique_identifier_msgs/msg/UUID", action.getSendGoalRequestContext().resolveNestedRosTypeName("unique_identifier_msgs/UUID"));
      assertEquals("us.ihmc.jros2.ROS2ActionType.SendGoalRequest<Fibonacci_Goal>", action.getSendGoalRequestContext().getExtraImplements());
      assertEquals("us.ihmc.jros2.ROS2ActionType.SendGoalResponse", action.getSendGoalResponseContext().getExtraImplements());
      assertEquals("us.ihmc.jros2.ROS2ActionType.GetResultRequest", action.getGetResultRequestContext().getExtraImplements());
      assertEquals("us.ihmc.jros2.ROS2ActionType.GetResultResponse<Fibonacci_Result>", action.getGetResultResponseContext().getExtraImplements());
      assertEquals("us.ihmc.jros2.ROS2ActionType.FeedbackMessage<Fibonacci_Feedback>", action.getFeedbackMessageContext().getExtraImplements());
   }

   @Test
   public void testActionSeparatorValidation()
   {
      assertThrows(IllegalArgumentException.class, () -> ActionParser.parseAction("int32 order\n---\nint32 res\n", "pkg/Bad.action"));
      assertThrows(IllegalArgumentException.class, () -> ActionParser.parseAction("a\n---\nb\n---\nc\n---\nd\n", "pkg/Bad.action"));
   }

   @Test
   public void testGenerateSrvAndActionIncludingCollisionFallback(@TempDir Path tempDir) throws Exception
   {
      Path pkgDir = tempDir.resolve("custom_pkg");
      Files.createDirectories(pkgDir.resolve("msg"));
      Files.createDirectories(pkgDir.resolve("srv"));
      Files.createDirectories(pkgDir.resolve("action"));
      Files.writeString(pkgDir.resolve("package.xml"), "<package><name>custom_pkg</name></package>");
      Files.writeString(pkgDir.resolve("msg/Same.msg"), "int32 value\n");
      Files.writeString(pkgDir.resolve("srv/Same.srv"), "int32 x\n---\nint32 y\n");
      Files.writeString(pkgDir.resolve("action/Same.action"), "int32 target\n---\nbool ok\n---\nfloat32 progress\n");
      Files.writeString(pkgDir.resolve("srv/UnknownDep.srv"), "missing_pkg/Missing m\n---\n");

      Path outDir = tempDir.resolve("out");
      int count = new jros2InterfaceGenerator().addPackagePath(pkgDir).setOutputDir(outDir).generate();
      assertTrue(count >= 15);
      // msg keeps Same.java; colliding service and action descriptors fall back cleanly
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same_Request.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same_Response.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same_Service.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same_Action.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/Same_SendGoal_Request.java")));
      assertTrue(Files.isRegularFile(outDir.resolve("custom_pkg/UnknownDep_Request.java")));
      assertTrue(Files.readString(outDir.resolve("custom_pkg/UnknownDep_Request.java")).contains("serviceTypeHash = null;"));
   }
}
