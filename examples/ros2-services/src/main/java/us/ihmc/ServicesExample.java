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
package us.ihmc;

import example_interfaces.AddTwoInts;
import example_interfaces.AddTwoInts_Request;
import example_interfaces.AddTwoInts_Response;
import us.ihmc.jros2.ROS2Client;
import us.ihmc.jros2.ROS2Node;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates ROS 2 services ({@code example_interfaces/srv/AddTwoInts}).
 * <p>
 * Run with no arguments for a self-contained server + client demo, or pass {@code --server} to keep the server
 * running for external ROS 2 CLI calls:
 * <pre>{@code
 * ros2 service call /add_two_ints example_interfaces/srv/AddTwoInts "{a: 2, b: 3}"
 * }</pre>
 */
public class ServicesExample
{
   public static void main(String[] args) throws Exception
   {
      boolean serverOnly = Arrays.asList(args).contains("--server");

      try (ROS2Node serverNode = new ROS2Node("add_two_ints_server"))
      {
         serverNode.createService("/add_two_ints", AddTwoInts.TYPE, (request, response) ->
         {
            long sum = request.getA() + request.getB();
            response.setSum(sum);
            System.out.printf("Server: %d + %d = %d%n", request.getA(), request.getB(), sum);
         });

         if (serverOnly)
         {
            System.out.println("Service /add_two_ints ready. Press Ctrl+C to stop.");
            CountDownLatch stop = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "ServicesShutdown"));
            stop.await();
            return;
         }

         try (ROS2Node clientNode = new ROS2Node("add_two_ints_client"))
         {
            ROS2Client<AddTwoInts_Request, AddTwoInts_Response> client = clientNode.createClient("/add_two_ints", AddTwoInts.TYPE);

            if (!client.waitForService(5000))
            {
               throw new IllegalStateException("Service /add_two_ints not available within 5 s");
            }

            // 1. Synchronous-style request using CompletableFuture.get()
            AddTwoInts_Request request = new AddTwoInts_Request();
            request.setA(2);
            request.setB(3);
            AddTwoInts_Response response = client.sendRequest(request).get(5, TimeUnit.SECONDS);
            System.out.printf("Client: 2 + 3 -> %d%n", response.getSum());

            // 2. Concurrent asynchronous requests
            AddTwoInts_Request reqA = new AddTwoInts_Request();
            reqA.setA(10);
            reqA.setB(25);
            AddTwoInts_Request reqB = new AddTwoInts_Request();
            reqB.setA(100);
            reqB.setB(234);

            CompletableFuture<AddTwoInts_Response> futureA = client.sendRequest(reqA);
            CompletableFuture<AddTwoInts_Response> futureB = client.sendRequest(reqB);
            CompletableFuture.allOf(futureA, futureB).get(5, TimeUnit.SECONDS);

            System.out.printf("Client: 10 + 25 -> %d%n", futureA.get().getSum());
            System.out.printf("Client: 100 + 234 -> %d%n", futureB.get().getSum());
         }
      }
   }
}
