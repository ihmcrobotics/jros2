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

import example_interfaces.AddTwoInts;
import example_interfaces.AddTwoInts_Request;
import example_interfaces.AddTwoInts_Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import std_srvs.Empty;
import std_srvs.Empty_Request;
import std_srvs.Empty_Response;
import us.ihmc.fastddsjava.natives.fastddsjava;
import us.ihmc.fastddsjava.profiles.gen.OctectVectorQosPolicyType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class ROS2ServiceTest
{
   private static final long TIMEOUT_MS = 10000;

   @Test
   @Timeout(30)
   public void testBasicServiceCallAndEmptyService() throws Exception
   {
      assertTrue(fastddsjava.abiVersion() >= fastddsjava.ABI_V3, "Expected ABI v3 natives");

      try (ROS2Node serverNode = new ROS2Node("svc_server");
           ROS2Node clientNode = new ROS2Node("svc_client"))
      {
         ROS2Service<AddTwoInts_Request, AddTwoInts_Response> service =
               serverNode.createService("/test_add", AddTwoInts.TYPE, (req, res) -> res.setSum(req.getA() + req.getB()));
         assertNotNull(service);
         assertEquals("/test_add", service.getServiceName());
         assertEquals(AddTwoInts_Request.class, service.getRequestType());
         assertEquals(AddTwoInts_Response.class, service.getResponseType());
         assertEquals(1, serverNode.getServices().size());
         assertEquals(0, serverNode.getPublishers().size());
         assertEquals(0, serverNode.getSubscriptions().size());
         // Service endpoints are still announced on ROS2Graph
         ROS2Graph.NodeSnapshot serverGraph = serverNode.graphSnapshot();
         assertEquals(1, serverGraph.readerGuids.size());
         assertEquals(1, serverGraph.writerGuids.size());

         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("/test_add", AddTwoInts.TYPE);
         assertNotNull(client);
         assertEquals("/test_add", client.getServiceName());
         assertEquals(AddTwoInts_Request.class, client.getRequestType());
         assertEquals(AddTwoInts_Response.class, client.getResponseType());
         assertEquals(1, clientNode.getClients().size());
         assertTrue(client.waitForService(TIMEOUT_MS));
         assertTrue(client.isServiceAvailable());

         for (int i = 0; i < 10; ++i)
         {
            AddTwoInts_Request request = new AddTwoInts_Request();
            request.setA(i);
            request.setB(i * 10);
            AddTwoInts_Response response = client.sendRequest(request).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            assertEquals(i + i * 10, response.getSum());
         }
         assertEquals(0, client.getPendingRequestCount());

         // Empty service using class-argument overloads
         AtomicInteger emptyCalls = new AtomicInteger();
         ROS2Service<Empty_Request, Empty_Response> emptySvc =
               serverNode.createService("/test_empty", Empty_Request.class, Empty_Response.class, (req, res) -> emptyCalls.incrementAndGet());
         ROS2Client<Empty_Request, Empty_Response> emptyClient = clientNode.createClient("/test_empty", Empty_Request.class, Empty_Response.class);
         assertTrue(emptyClient.waitForService(TIMEOUT_MS));
         assertNotNull(emptyClient.sendRequest(new Empty_Request()).get(TIMEOUT_MS, TimeUnit.MILLISECONDS));
         assertEquals(1, emptyCalls.get());

         assertTrue(serverNode.destroyService(emptySvc));
         assertFalse(serverNode.destroyService(emptySvc));
         assertTrue(emptySvc.isClosed());
         assertTrue(clientNode.destroyClient(emptyClient));
         assertFalse(clientNode.destroyClient(emptyClient));
         assertTrue(emptyClient.isClosed());
      }
   }

   @Test
   @Timeout(30)
   public void testNamespaceAndRelativeServiceNames() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("srv", ROS2NodeOptions.defaults().namespace("/robot"));
           ROS2Node clientNode = new ROS2Node("cli", ROS2NodeOptions.defaults().namespace("/robot")))
      {
         ROS2Service<AddTwoInts_Request, AddTwoInts_Response> service =
               serverNode.createService("add", AddTwoInts.TYPE, (req, res) -> res.setSum(req.getA() + req.getB()));
         assertEquals("/robot/add", service.getServiceName());

         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("add", AddTwoInts.TYPE);
         assertEquals("/robot/add", client.getServiceName());
         assertTrue(client.waitForService(TIMEOUT_MS));

         AddTwoInts_Request request = new AddTwoInts_Request();
         request.setA(20);
         request.setB(22);
         assertEquals(42, client.sendRequest(request).get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getSum());
      }
   }

   @Test
   @Timeout(30)
   public void testMultipleClientsAndConcurrentRequests() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("multi_srv");
           ROS2Node clientNode1 = new ROS2Node("multi_cli_1");
           ROS2Node clientNode2 = new ROS2Node("multi_cli_2"))
      {
         ROS2QoSProfile burstQos = new ROS2QoSProfile(ROS2QoSProfile.SERVICES_DEFAULT);
         burstQos.depth(50);
         ROS2Service<AddTwoInts_Request, AddTwoInts_Response> service =
               serverNode.createService("/multi_add", AddTwoInts.TYPE, (req, res) -> res.setSum(req.getA() + req.getB()), burstQos);
         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client1 = clientNode1.createClient("/multi_add", AddTwoInts.TYPE, burstQos);
         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client2 = clientNode2.createClient("/multi_add", AddTwoInts.TYPE, burstQos);
         assertTrue(client1.waitForService(TIMEOUT_MS));
         assertTrue(client2.waitForService(TIMEOUT_MS));
         PubSubTestTools.awaitCondition(() -> service.getRequestSubscription().getSubscriptionMatchedStatus() >= 2
                                              && service.getResponsePublisher().getPublicationMatchedStatus() >= 2,
                                        TIMEOUT_MS,
                                        "server did not match both clients");

         List<CompletableFuture<AddTwoInts_Response>> futures1 = new ArrayList<>();
         List<CompletableFuture<AddTwoInts_Response>> futures2 = new ArrayList<>();
         for (int i = 0; i < 15; ++i)
         {
            AddTwoInts_Request r1 = new AddTwoInts_Request();
            r1.setA(i);
            r1.setB(100);
            futures1.add(client1.sendRequest(r1));

            AddTwoInts_Request r2 = new AddTwoInts_Request();
            r2.setA(i);
            r2.setB(200);
            futures2.add(client2.sendRequest(r2));
         }

         for (int i = 0; i < 15; ++i)
         {
            assertEquals(i + 100, futures1.get(i).get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getSum());
            assertEquals(i + 200, futures2.get(i).get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getSum());
         }
      }
   }

   @Test
   @Timeout(30)
   public void testCallbackExceptionAndClientCloseCancelsPending() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("err_srv");
           ROS2Node clientNode = new ROS2Node("err_cli"))
      {
         serverNode.createService("/err_add", AddTwoInts.TYPE, (req, res) ->
         {
            if (req.getA() < 0)
            {
               throw new RuntimeException("negative not allowed");
            }
            res.setSum(req.getA() + req.getB());
         });
         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("/err_add", AddTwoInts.TYPE);
         assertTrue(client.waitForService(TIMEOUT_MS));

         AddTwoInts_Request bad = new AddTwoInts_Request();
         bad.setA(-1);
         bad.setB(5);
         CompletableFuture<AddTwoInts_Response> badFuture = client.sendRequest(bad);

         // Subsequent valid request still succeeds
         AddTwoInts_Request good = new AddTwoInts_Request();
         good.setA(3);
         good.setB(4);
         assertEquals(7, client.sendRequest(good).get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getSum());
         assertFalse(badFuture.isDone());
         assertEquals(1, client.getPendingRequestCount());

         // Closing client cancels pending future and rejects new requests
         assertTrue(clientNode.destroyClient(client));
         assertThrows(CancellationException.class, () -> badFuture.get(TIMEOUT_MS, TimeUnit.MILLISECONDS));

         ExecutionException closedEx = assertThrows(ExecutionException.class, () -> client.sendRequest(good).get(TIMEOUT_MS, TimeUnit.MILLISECONDS));
         assertInstanceOf(IllegalStateException.class, closedEx.getCause());
         assertFalse(client.waitForService(50));
      }
   }

   @Test
   @Timeout(30)
   public void testAsyncNodeSupportsServices() throws Exception
   {
      try (AsyncROS2Node serverNode = new AsyncROS2Node("async_srv");
           AsyncROS2Node clientNode = new AsyncROS2Node("async_cli"))
      {
         serverNode.createService("/async_add", AddTwoInts.TYPE, (req, res) -> res.setSum(req.getA() + req.getB()));
         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("/async_add", AddTwoInts.TYPE);
         assertTrue(client.waitForService(TIMEOUT_MS));

         AddTwoInts_Request req = new AddTwoInts_Request();
         req.setA(7);
         req.setB(8);
         assertEquals(15, client.sendRequest(req).get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getSum());
      }
   }

   @Test
   @Timeout(30)
   public void testServiceValidationAndClosedNode()
   {
      ROS2Node node = new ROS2Node("svc_val");
      try
      {
         assertThrows(IllegalArgumentException.class, () -> node.createService("/s", (ROS2ServiceType<AddTwoInts_Request, AddTwoInts_Response>) null, (r, s) -> {}));
         assertThrows(IllegalArgumentException.class, () -> node.createService("/s", AddTwoInts.TYPE, null));
         assertThrows(IllegalArgumentException.class, () -> node.createService("/s", null, AddTwoInts_Response.class, (r, s) -> {}));
         assertThrows(IllegalArgumentException.class, () -> node.createClient("/s", (ROS2ServiceType<AddTwoInts_Request, AddTwoInts_Response>) null));
         assertThrows(IllegalArgumentException.class, () -> node.createClient("/s", AddTwoInts_Request.class, null));
         assertFalse(node.destroyService(null));
         assertFalse(node.destroyClient(null));
      }
      finally
      {
         node.close();
      }
      assertNull(node.createService("/s", AddTwoInts.TYPE, (r, s) -> {}));
      assertNull(node.createClient("/s", AddTwoInts.TYPE));
   }

   @Test
   public void testSampleIdentityAndServiceUserData()
   {
      Guid g1 = new Guid();
      g1.getValue()[0] = 1;
      g1.getValue()[15] = 4;
      SampleIdentity id1 = new SampleIdentity(g1, 42L);
      SampleIdentity id2 = new SampleIdentity();
      id2.set(id1);
      assertEquals(id1, id2);
      assertEquals(id1.hashCode(), id2.hashCode());
      assertTrue(id1.toString().contains("42"));
      id2.reset();
      assertNotEquals(id1, id2);
      assertEquals(SampleIdentity.UNKNOWN_SEQUENCE_NUMBER, id2.getSequenceNumber());

      assertEquals("rq/add_two_intsRequest", ROS2Names.ddsServiceRequestTopicName("/add_two_ints"));
      assertEquals("rr/add_two_intsReply", ROS2Names.ddsServiceResponseTopicName("/add_two_ints"));

      OctectVectorQosPolicyType ud = QoSTools.typeHashUserData(AddTwoInts_Request.typeHash, AddTwoInts.typeHash);
      assertNotNull(ud);
      String hex = String.join("", ud.getValue()).replace(".", "");
      byte[] bytes = new byte[hex.length() / 2];
      for (int i = 0; i < bytes.length; ++i)
      {
         bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
      }
      String ascii = new String(bytes, StandardCharsets.US_ASCII);
      assertEquals("typehash=" + AddTwoInts_Request.typeHash + ";sertypehash=" + AddTwoInts.typeHash + ";", ascii);
      assertNull(QoSTools.typeHashUserData(null, null));
      assertNotNull(QoSTools.typeHashUserData(AddTwoInts_Request.typeHash, null));
      assertEquals(id1, id1);
      assertNotEquals(id1, null);
      assertNotEquals(id1, "not an id");
      assertEquals(AddTwoInts_Request.class, AddTwoInts.TYPE.getRequestType());
      assertEquals(AddTwoInts_Response.class, AddTwoInts.TYPE.getResponseType());
      assertThrows(NullPointerException.class, () -> new ROS2ServiceType<>(null, AddTwoInts_Response.class));
      assertThrows(NullPointerException.class, () -> new ROS2ServiceType<>(AddTwoInts_Request.class, null));
   }

   @Test
   @Timeout(30)
   public void testWaitForServiceZeroAndSendNullAndDestroyFromCallback() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("edge_srv");
           ROS2Node clientNode = new ROS2Node("edge_cli"))
      {
         ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("/edge_add", AddTwoInts.TYPE);
         assertFalse(client.waitForService(0));
         assertFalse(client.waitForService(20));
         assertThrows(NullPointerException.class, () -> client.sendRequest(null));

         java.util.concurrent.CountDownLatch destroyed = new java.util.concurrent.CountDownLatch(1);
         @SuppressWarnings("unchecked")
         ROS2Service<AddTwoInts_Request, AddTwoInts_Response>[] ref = new ROS2Service[1];
         ref[0] = serverNode.createService("/edge_add", AddTwoInts.TYPE, (req, res) ->
         {
            res.setSum(req.getA() + req.getB());
            if (req.getA() == 999)
            {
               serverNode.destroyService(ref[0]);
               destroyed.countDown();
            }
         });
         assertTrue(client.waitForService(TIMEOUT_MS));
         assertTrue(client.waitForService(0));

         AddTwoInts_Request req = new AddTwoInts_Request();
         req.setA(999);
         req.setB(1);
         client.sendRequest(req);
         assertTrue(destroyed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS), "destroying service from its own callback must not deadlock");
         assertTrue(ref[0].isClosed());
      }
   }
}
