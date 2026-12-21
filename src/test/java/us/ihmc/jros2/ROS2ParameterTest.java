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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import rcl_interfaces.DescribeParameters;
import rcl_interfaces.DescribeParameters_Request;
import rcl_interfaces.DescribeParameters_Response;
import rcl_interfaces.GetParameterTypes;
import rcl_interfaces.GetParameterTypes_Request;
import rcl_interfaces.GetParameterTypes_Response;
import rcl_interfaces.GetParameters;
import rcl_interfaces.GetParameters_Request;
import rcl_interfaces.GetParameters_Response;
import rcl_interfaces.ListParameters;
import rcl_interfaces.ListParameters_Request;
import rcl_interfaces.ListParameters_Response;
import rcl_interfaces.Parameter;
import rcl_interfaces.ParameterEvent;
import rcl_interfaces.SetParameters;
import rcl_interfaces.SetParametersAtomically;
import rcl_interfaces.SetParametersAtomically_Request;
import rcl_interfaces.SetParametersAtomically_Response;
import rcl_interfaces.SetParameters_Request;
import rcl_interfaces.SetParameters_Response;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

public class ROS2ParameterTest
{
   private static final long TIMEOUT_MS = 10000;

   @Test
   public void testParameterValueTypesAndConversions()
   {
      assertEquals(ROS2ParameterType.NOT_SET, ROS2Parameter.of("n", null).getType());
      assertTrue(ROS2Parameter.of("b", true).asBoolean());
      assertEquals(42L, ROS2Parameter.of("i", 42).asLong());
      assertEquals(42, ROS2Parameter.of("i", (short) 42).asInt());
      assertEquals(3.5, ROS2Parameter.of("d", 3.5f).asDouble(), 1e-6);
      assertEquals("hi", ROS2Parameter.of("s", new StringBuilder("hi")).asString());
      assertArrayEquals(new byte[] {1, 2}, ROS2Parameter.of("ba", new byte[] {1, 2}).asByteArray());
      assertArrayEquals(new boolean[] {true, false}, ROS2Parameter.of("bla", Arrays.asList(true, false)).asBooleanArray());
      assertArrayEquals(new long[] {1L, 2L}, ROS2Parameter.of("ia", new int[] {1, 2}).asLongArray());
      assertArrayEquals(new long[] {3L, 4L}, ROS2Parameter.of("il", Arrays.asList(3, 4L)).asLongArray());
      assertArrayEquals(new double[] {1.0, 2.5}, ROS2Parameter.of("da", new float[] {1.0f, 2.5f}).asDoubleArray(), 1e-6);
      assertArrayEquals(new double[] {1.5, 2.5}, ROS2Parameter.of("dl", Arrays.asList(1.5, 2.5f)).asDoubleArray(), 1e-6);
      assertArrayEquals(new String[] {"a", "b"}, ROS2Parameter.of("sa", Arrays.asList("a", "b")).asStringArray());

      // Defensive copy of arrays
      long[] src = new long[] {10, 20};
      ROS2Parameter p = ROS2Parameter.of("arr", src);
      src[0] = 99;
      assertEquals(10, p.asLongArray()[0]);
      long[] got = (long[]) p.getValue();
      got[0] = 88;
      assertEquals(10, p.asLongArray()[0]);

      // Type mismatch and invalid inputs
      assertThrows(IllegalStateException.class, () -> p.asString());
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("bad", new Object()));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("empty", Collections.emptyList()));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("mixed", Arrays.asList(1, "x")));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("nullElem", Collections.singletonList(null)));
      assertThrows(IllegalArgumentException.class, () -> ROS2ParameterType.fromId((byte) 99));

      // equals, hashCode, toString
      ROS2Parameter p2 = ROS2Parameter.of("arr", new long[] {10, 20});
      assertEquals(p, p2);
      assertEquals(p.hashCode(), p2.hashCode());
      assertTrue(p.toString().contains("integer_array"));

      ROS2ParameterDescriptor d1 = ROS2ParameterDescriptor.DEFAULT.withDescription("desc").withAdditionalConstraints(">0").withReadOnly(true).withDynamicTyping(false);
      ROS2ParameterDescriptor d2 = new ROS2ParameterDescriptor("desc", ">0", true, false);
      assertEquals(d1, d1);
      assertEquals(d1, d2);
      assertEquals(d1.hashCode(), d2.hashCode());
      assertNotEquals(d1, null);
      assertNotEquals(d1, "not a descriptor");
      assertNotEquals(d1, d1.withDescription("other"));
      assertNotEquals(d1, d1.withAdditionalConstraints("other"));
      assertNotEquals(d1, d1.withReadOnly(false));
      assertNotEquals(d1, d1.withDynamicTyping(true));
      assertTrue(d1.toString().contains("desc"));

      ROS2SetParametersResult r1 = ROS2SetParametersResult.failure("nope");
      assertFalse(r1.isSuccessful());
      assertEquals("nope", r1.getReason());
      assertEquals(r1, r1);
      assertEquals(r1, new ROS2SetParametersResult(false, "nope"));
      assertNotEquals(r1, null);
      assertNotEquals(r1, "not a result");
      assertNotEquals(r1, ROS2SetParametersResult.SUCCESS);
      assertNotEquals(r1, ROS2SetParametersResult.failure("other"));
      assertEquals(r1.hashCode(), new ROS2SetParametersResult(false, "nope").hashCode());
      assertTrue(ROS2SetParametersResult.SUCCESS.toString().contains("true"));
      assertTrue(r1.toString().contains("nope"));
   }

   @Test
   @Timeout(30)
   public void testLocalParametersCallbacksAndValidation()
   {
      try (ROS2Node node = new ROS2Node("local_params"))
      {
         // Lazy startup: no parameter endpoints before first declaration
         assertEquals(0, node.graphSnapshot().readerGuids.size());
         assertEquals(0, node.graphSnapshot().writerGuids.size());

         node.declareParameter("count", 5);
         assertTrue(node.hasParameter("count"));
         assertEquals(5, node.getParameter("count").asInt());
         assertEquals(1, node.getParameters().size());
         // 6 services (6 readers + 6 writers) + 1 /parameter_events writer = 6 readers, 7 writers
         assertEquals(6, node.graphSnapshot().readerGuids.size());
         assertEquals(7, node.graphSnapshot().writerGuids.size());

         // Duplicate / empty / missing checks
         assertThrows(IllegalStateException.class, () -> node.declareParameter("count", 1));
         assertThrows(IllegalArgumentException.class, () -> node.declareParameter("", 1));
         assertThrows(IllegalStateException.class, () -> node.getParameter("missing"));
         assertThrows(IllegalStateException.class, () -> node.describeParameter("missing"));

         // Read-only & static typing rules
         node.declareParameter("ro", "fixed", ROS2ParameterDescriptor.DEFAULT.withDescription("const").withReadOnly(true));
         assertFalse(node.setParameter("ro", "changed").isSuccessful());
         assertThrows(IllegalStateException.class, () -> node.undeclareParameter("ro"));
         assertFalse(node.setParameter("count", "wrong_type").isSuccessful());
         assertFalse(node.setParameter("count", null).isSuccessful());
         assertThrows(IllegalStateException.class, () -> node.undeclareParameter("count"));
         assertFalse(node.setParameter("undeclared", 1).isSuccessful());
         assertFalse(node.setParameters(Collections.emptyList()).isSuccessful());

         // Dynamic typing + undeclare
         node.declareParameter("dyn", 10, ROS2ParameterDescriptor.DEFAULT.withDynamicTyping(true));
         assertTrue(node.setParameter("dyn", "now_a_string").isSuccessful());
         assertEquals("now_a_string", node.getParameter("dyn").asString());
         node.undeclareParameter("dyn");
         assertFalse(node.hasParameter("dyn"));

         // Callbacks + atomic rollback
         ROS2ParameterCallback positiveOnly = params ->
         {
            for (ROS2Parameter p : params)
            {
               if (p.getName().equals("count") && p.asLong() < 0)
               {
                  return ROS2SetParametersResult.failure("must be >= 0");
               }
            }
            return ROS2SetParametersResult.SUCCESS;
         };
         node.addOnSetParametersCallback(positiveOnly);
         node.declareParameter("other", 1);

         ROS2SetParametersResult rejected = node.setParameters(Arrays.asList(ROS2Parameter.of("other", 99), ROS2Parameter.of("count", -5)));
         assertFalse(rejected.isSuccessful());
         assertEquals("must be >= 0", rejected.getReason());
         assertEquals(1, node.getParameter("other").asInt(), "atomic rollback");
         assertEquals(5, node.getParameter("count").asInt());

         assertTrue(node.removeOnSetParametersCallback(positiveOnly));
         assertTrue(node.setParameter("count", -5).isSuccessful());
         assertEquals(-5, node.getParameter("count").asInt());
      }
   }

   @Test
   @Timeout(30)
   public void testRemoteParameterServicesAndEventsWithNamespace() throws Exception
   {
      try (ROS2Node target = new ROS2Node("param_target", ROS2NodeOptions.defaults().namespace("/robot"));
           ROS2Node clientNode = new ROS2Node("param_client"))
      {
         BlockingQueue<ParameterEvent> events = new LinkedBlockingQueue<>();
         ROS2Subscription<ParameterEvent> eventSub = clientNode.createSubscription(
               new ROS2Topic<>("/parameter_events", ParameterEvent.class, ROS2QoSProfile.PARAMETER_EVENTS),
               reader ->
               {
                  ParameterEvent e = new ParameterEvent();
                  if (reader.read(e) && "/robot/param_target".equals(e.getNodeAsString()))
                  {
                     events.offer(e);
                  }
               });

         target.declareParameter("gain.p", 1.5, ROS2ParameterDescriptor.DEFAULT.withDescription("P gain").withAdditionalConstraints(">= 0"));
         target.declareParameter("gain.i", 0.2);
         target.declareParameter("gain.nested.d", 0.05);
         target.declareParameter("mode", "fast", ROS2ParameterDescriptor.DEFAULT.withDynamicTyping(true));
         target.declareParameter("locked", true, ROS2ParameterDescriptor.DEFAULT.withReadOnly(true));

         String prefix = "/robot/param_target/";
         ROS2Client<ListParameters_Request, ListParameters_Response> listCli = clientNode.createClient(prefix + "list_parameters", ListParameters.TYPE, ROS2QoSProfile.PARAMETERS);
         ROS2Client<GetParameters_Request, GetParameters_Response> getCli = clientNode.createClient(prefix + "get_parameters", GetParameters.TYPE, ROS2QoSProfile.PARAMETERS);
         ROS2Client<GetParameterTypes_Request, GetParameterTypes_Response> typesCli = clientNode.createClient(prefix + "get_parameter_types", GetParameterTypes.TYPE, ROS2QoSProfile.PARAMETERS);
         ROS2Client<SetParameters_Request, SetParameters_Response> setCli = clientNode.createClient(prefix + "set_parameters", SetParameters.TYPE, ROS2QoSProfile.PARAMETERS);
         ROS2Client<SetParametersAtomically_Request, SetParametersAtomically_Response> setAtomicCli = clientNode.createClient(prefix + "set_parameters_atomically", SetParametersAtomically.TYPE, ROS2QoSProfile.PARAMETERS);
         ROS2Client<DescribeParameters_Request, DescribeParameters_Response> descCli = clientNode.createClient(prefix + "describe_parameters", DescribeParameters.TYPE, ROS2QoSProfile.PARAMETERS);

         assertTrue(listCli.waitForService(TIMEOUT_MS));
         assertTrue(getCli.waitForService(TIMEOUT_MS));
         assertTrue(typesCli.waitForService(TIMEOUT_MS));
         assertTrue(setCli.waitForService(TIMEOUT_MS));
         assertTrue(setAtomicCli.waitForService(TIMEOUT_MS));
         assertTrue(descCli.waitForService(TIMEOUT_MS));
         assertTrue(eventSub.waitForPublisher(TIMEOUT_MS));

         // list_parameters: recursive
         ListParameters_Request listReq = new ListParameters_Request();
         listReq.setDepth(ListParameters_Request.DEPTH_RECURSIVE);
         ListParameters_Response listRes = listCli.sendRequest(listReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(5, listRes.getResult().getNames().size());
         assertTrue(Arrays.asList(listRes.getResult().getPrefixes().toStringArray()).contains("gain"));
         assertTrue(Arrays.asList(listRes.getResult().getPrefixes().toStringArray()).contains("gain.nested"));

         // list_parameters: prefix + depth 1
         ListParameters_Request prefixed = new ListParameters_Request();
         prefixed.getPrefixes().add("gain");
         prefixed.setDepth(1);
         ListParameters_Response prefixedRes = listCli.sendRequest(prefixed).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(Arrays.asList("gain.p", "gain.i"), Arrays.asList(prefixedRes.getResult().getNames().toStringArray()));

         // get_parameters (known + unknown)
         GetParameters_Request getReq = new GetParameters_Request();
         getReq.getNames().add("gain.p");
         getReq.getNames().add("unknown");
         GetParameters_Response getRes = getCli.sendRequest(getReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(2, getRes.getValues().size());
         assertEquals(1.5, getRes.getValues().get(0).getDoubleValue(), 1e-9);
         assertEquals(ROS2ParameterType.NOT_SET.getId(), getRes.getValues().get(1).getType());

         // get_parameter_types
         GetParameterTypes_Request typesReq = new GetParameterTypes_Request();
         typesReq.getNames().add("gain.p");
         typesReq.getNames().add("locked");
         typesReq.getNames().add("unknown");
         GetParameterTypes_Response typesRes = typesCli.sendRequest(typesReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(ROS2ParameterType.DOUBLE.getId(), typesRes.getTypes().get(0));
         assertEquals(ROS2ParameterType.BOOL.getId(), typesRes.getTypes().get(1));
         assertEquals(ROS2ParameterType.NOT_SET.getId(), typesRes.getTypes().get(2));

         // describe_parameters
         DescribeParameters_Request descReq = new DescribeParameters_Request();
         descReq.getNames().add("gain.p");
         descReq.getNames().add("unknown");
         DescribeParameters_Response descRes = descCli.sendRequest(descReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals("P gain", descRes.getDescriptors().get(0).getDescriptionAsString());
         assertEquals(">= 0", descRes.getDescriptors().get(0).getAdditionalConstraintsAsString());
         assertEquals(ROS2ParameterType.NOT_SET.getId(), descRes.getDescriptors().get(1).getType());

         // set_parameters (non-atomic: 1 succeeds, 1 read-only fails)
         SetParameters_Request setReq = new SetParameters_Request();
         Parameter pOk = setReq.getParameters().add();
         ROS2Parameter.of("gain.p", 2.5).toMessage(pOk);
         Parameter pFail = setReq.getParameters().add();
         ROS2Parameter.of("locked", false).toMessage(pFail);
         SetParameters_Response setRes = setCli.sendRequest(setReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(setRes.getResults().get(0).getSuccessful());
         assertFalse(setRes.getResults().get(1).getSuccessful());
         assertEquals(2.5, target.getParameter("gain.p").asDouble(), 1e-9);

         ParameterEvent changeEvent = pollEvent(events, e -> e.getChangedParameters().size() > 0);
         assertNotNull(changeEvent, "expected changed_parameters event");
         assertEquals(1, changeEvent.getChangedParameters().size());
         assertEquals("gain.p", changeEvent.getChangedParameters().get(0).getNameAsString());

         // set_parameters_atomically: undeclare dynamic param via NOT_SET
         SetParametersAtomically_Request atomicReq = new SetParametersAtomically_Request();
         ROS2Parameter.of("mode", null).toMessage(atomicReq.getParameters().add());
         SetParametersAtomically_Response atomicRes = setAtomicCli.sendRequest(atomicReq).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(atomicRes.getResult().getSuccessful());
         assertFalse(target.hasParameter("mode"));

         ParameterEvent deleteEvent = pollEvent(events, e -> e.getDeletedParameters().size() > 0);
         assertNotNull(deleteEvent, "expected deleted_parameters event");
         assertEquals(1, deleteEvent.getDeletedParameters().size());
         assertEquals("mode", deleteEvent.getDeletedParameters().get(0).getNameAsString());

         // describe_parameters with empty names returns all declared parameters
         DescribeParameters_Response descAll = descCli.sendRequest(new DescribeParameters_Request()).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(4, descAll.getDescriptors().size());
      }
   }

   private static ParameterEvent pollEvent(BlockingQueue<ParameterEvent> events, java.util.function.Predicate<ParameterEvent> match) throws InterruptedException
   {
      long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
      while (true)
      {
         long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
         if (remainingMs <= 0)
            return null;
         ParameterEvent event = events.poll(remainingMs, TimeUnit.MILLISECONDS);
         if (event == null)
            return null;
         if (match.test(event))
            return event;
      }
   }

   @Test
   @Timeout(30)
   public void testAllParameterTypesRoundTripAndCallbackFailures()
   {
      ROS2Parameter[] samples = {
            ROS2Parameter.of("t0", null),
            ROS2Parameter.of("t1", true),
            ROS2Parameter.of("t2", 123456789L),
            ROS2Parameter.of("t3", 3.14159),
            ROS2Parameter.of("t4", "hello"),
            ROS2Parameter.of("t5", new byte[] {1, -2, 3}),
            ROS2Parameter.of("t6", new boolean[] {true, false, true}),
            ROS2Parameter.of("t7", new long[] {10L, -20L}),
            ROS2Parameter.of("t8", new double[] {0.5, -1.5}),
            ROS2Parameter.of("t9", new String[] {"x", "y"})
      };
      for (ROS2Parameter original : samples)
      {
         Parameter msg = new Parameter();
         original.toMessage(msg);
         ROS2Parameter decoded = ROS2Parameter.fromMessage(msg.getNameAsString(), msg.getValue());
         assertEquals(original, decoded, "round-trip for " + original.getType());
         assertEquals(original.hashCode(), decoded.hashCode());
         assertNotNull(original.toString());
      }

      // Accessor type-mismatch checks
      ROS2Parameter str = ROS2Parameter.of("s", "abc");
      assertThrows(IllegalStateException.class, str::asBoolean);
      assertThrows(IllegalStateException.class, str::asLong);
      assertThrows(IllegalStateException.class, str::asDouble);
      assertThrows(IllegalStateException.class, str::asByteArray);
      assertThrows(IllegalStateException.class, str::asBooleanArray);
      assertThrows(IllegalStateException.class, str::asLongArray);
      assertThrows(IllegalStateException.class, str::asDoubleArray);
      assertThrows(IllegalStateException.class, str::asStringArray);
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", new String[] {"ok", null}));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", Arrays.asList(1, null)));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", Arrays.asList(true, "no")));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", Arrays.asList(1.0, "no")));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", Arrays.asList("a", 1)));
      assertThrows(IllegalArgumentException.class, () -> ROS2Parameter.of("a", Collections.singletonList(new Object())));

      try (ROS2Node node = new ROS2Node("param_cb_edge"))
      {
         node.declareParameter("a", 1);
         assertEquals(ROS2ParameterDescriptor.DEFAULT, node.describeParameter("a"));

         // Callback throwing runtime exception fails atomically
         ROS2ParameterCallback throwing = params -> { throw new RuntimeException("boom"); };
         node.addOnSetParametersCallback(throwing);
         assertFalse(node.setParameter("a", 2).isSuccessful());
         assertEquals(1, node.getParameter("a").asInt());
         assertThrows(IllegalArgumentException.class, () -> node.declareParameter("b", 2));
         assertFalse(node.hasParameter("b"));
         assertTrue(node.removeOnSetParametersCallback(throwing));

         // Callback returning null fails atomically
         ROS2ParameterCallback returningNull = params -> null;
         node.addOnSetParametersCallback(returningNull);
         assertFalse(node.setParameter("a", 3).isSuccessful());
         assertTrue(node.removeOnSetParametersCallback(returningNull));

         // Null element in setParameters list
         assertFalse(node.setParameters(Collections.singletonList(null)).isSuccessful());
         assertThrows(IllegalStateException.class, () -> node.undeclareParameter("missing"));
      }
   }
}
