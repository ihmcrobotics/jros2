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

import rcl_interfaces.ListParameters;
import rcl_interfaces.ListParameters_Request;
import rcl_interfaces.ListParameters_Response;
import rcl_interfaces.ParameterEvent;
import rcl_interfaces.ParameterType;
import rcl_interfaces.SetParameters;
import rcl_interfaces.SetParameters_Request;
import rcl_interfaces.SetParameters_Response;
import us.ihmc.jros2.ROS2Client;
import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2Parameter;
import us.ihmc.jros2.ROS2ParameterDescriptor;
import us.ihmc.jros2.ROS2QoSProfile;
import us.ihmc.jros2.ROS2SetParametersResult;
import us.ihmc.jros2.ROS2Topic;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates ROS 2 node parameters: declaration with descriptors, validation callbacks, atomic local updates,
 * remote inspection/updates via {@code rcl_interfaces} services, and {@code /parameter_events}.
 * <p>
 * Run with no arguments for a self-contained demo, or pass {@code --server} to keep the node running for
 * {@code ros2 param list /controller}, {@code ros2 param get /controller max_speed},
 * {@code ros2 param set /controller max_speed 2.5}, and {@code ros2 param describe /controller max_speed}.
 */
public class ParametersExample
{
   public static void main(String[] args) throws Exception
   {
      boolean serverOnly = Arrays.asList(args).contains("--server");

      try (ROS2Node controller = new ROS2Node("controller"))
      {
         // Declaring the first parameter lazily starts the node's 6 standard rcl_interfaces services and /parameter_events.
         controller.declareParameter("max_speed",
                                     1.5,
                                     ROS2ParameterDescriptor.DEFAULT.withDescription("Maximum velocity in m/s")
                                                                    .withAdditionalConstraints("Must be in (0.0, 5.0]"));
         controller.declareParameter("robot_name",
                                     "atlas",
                                     ROS2ParameterDescriptor.DEFAULT.withDescription("Fixed robot identifier").withReadOnly(true));
         controller.declareParameter("enabled", true);

         // Validation callback runs before local or remote changes are committed.
         controller.addOnSetParametersCallback(proposed ->
         {
            for (ROS2Parameter param : proposed)
            {
               if ("max_speed".equals(param.getName()))
               {
                  double speed = param.asDouble();
                  if (speed <= 0.0 || speed > 5.0)
                  {
                     return ROS2SetParametersResult.failure("max_speed must be in (0.0, 5.0], got " + speed);
                  }
               }
            }
            return ROS2SetParametersResult.SUCCESS;
         });

         if (serverOnly)
         {
            System.out.println("Node /controller ready with parameters: " + controller.getParameters());
            System.out.println("Press Ctrl+C to stop.");
            CountDownLatch stop = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "ParametersShutdown"));
            stop.await();
            return;
         }

         // 1. Local validation and atomic updates
         ROS2SetParametersResult rejected = controller.setParameter("max_speed", 10.0);
         System.out.println("Local set max_speed=10.0 -> " + rejected);

         ROS2SetParametersResult readOnlyRejected = controller.setParameter("robot_name", "other");
         System.out.println("Local set read-only robot_name -> " + readOnlyRejected);

         ROS2SetParametersResult accepted = controller.setParameters(List.of(ROS2Parameter.of("max_speed", 2.5),
                                                                             ROS2Parameter.of("enabled", false)));
         System.out.println("Atomic set max_speed=2.5, enabled=false -> " + accepted);
         System.out.println("Current parameters: " + controller.getParameters());

         // 2. Remote access from a second node over standard rcl_interfaces services + /parameter_events
         try (ROS2Node inspector = new ROS2Node("param_inspector"))
         {
            CountDownLatch eventReceived = new CountDownLatch(1);
            ROS2Topic<ParameterEvent> eventsTopic = new ROS2Topic<>("/parameter_events", ParameterEvent.class, ROS2QoSProfile.PARAMETER_EVENTS);
            var eventSubscription = inspector.createSubscription(eventsTopic, reader ->
            {
               ParameterEvent event = reader.read();
               if (event != null && "/controller".equals(event.getNodeAsString()) && event.getChangedParameters().size() > 0)
               {
                  rcl_interfaces.Parameter changed = event.getChangedParameters().get(0);
                  System.out.printf("Parameter event from %s: %s = %.2f%n",
                                    event.getNode(),
                                    changed.getName(),
                                    changed.getValue().getDoubleValue());
                  eventReceived.countDown();
               }
            });

            ROS2Client<ListParameters_Request, ListParameters_Response> listClient =
                  inspector.createClient("/controller/list_parameters", ListParameters.TYPE, ROS2QoSProfile.PARAMETERS);
            ROS2Client<SetParameters_Request, SetParameters_Response> setClient =
                  inspector.createClient("/controller/set_parameters", SetParameters.TYPE, ROS2QoSProfile.PARAMETERS);

            if (!listClient.waitForService(5000) || !setClient.waitForService(5000) || !eventSubscription.waitForPublisher(5000))
            {
               throw new IllegalStateException("Parameter services on /controller not available within 5 s");
            }

            ListParameters_Response listResponse = listClient.sendRequest(new ListParameters_Request()).get(5, TimeUnit.SECONDS);
            System.out.println("Remote list_parameters: " + Arrays.toString(listResponse.getResult().getNames().toStringArray()));

            SetParameters_Request remoteSet = new SetParameters_Request();
            rcl_interfaces.Parameter p = remoteSet.getParameters().add();
            p.setName("max_speed");
            p.getValue().setType(ParameterType.PARAMETER_DOUBLE);
            p.getValue().setDoubleValue(3.25);

            SetParameters_Response remoteResponse = setClient.sendRequest(remoteSet).get(5, TimeUnit.SECONDS);
            System.out.println("Remote set max_speed=3.25 -> successful=" + remoteResponse.getResults().get(0).getSuccessful()
                               + ", local value=" + controller.getParameter("max_speed").asDouble());

            if (!eventReceived.await(5, TimeUnit.SECONDS))
            {
               throw new IllegalStateException("Did not receive /parameter_events notification within 5 s");
            }
         }
      }
   }
}
