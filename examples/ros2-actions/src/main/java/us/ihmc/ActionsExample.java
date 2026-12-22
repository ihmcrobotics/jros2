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

import example_interfaces.Fibonacci;
import example_interfaces.Fibonacci_Feedback;
import example_interfaces.Fibonacci_Goal;
import example_interfaces.Fibonacci_Result;
import us.ihmc.fastddsjava.cdr.idl.IDLIntSequence;
import us.ihmc.jros2.ROS2ActionClient;
import us.ihmc.jros2.ROS2ActionResult;
import us.ihmc.jros2.ROS2ActionServerCallbacks;
import us.ihmc.jros2.ROS2CancelResponse;
import us.ihmc.jros2.ROS2ClientGoalHandle;
import us.ihmc.jros2.ROS2GoalResponse;
import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2ServerGoalHandle;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates ROS 2 actions ({@code example_interfaces/action/Fibonacci}): goal validation, feedback streaming,
 * normal completion, and cooperative cancellation.
 * <p>
 * Run with no arguments for a self-contained server + client demo, or pass {@code --server} to keep the action server
 * running for external ROS 2 CLI calls:
 * <pre>{@code
 * ros2 action send_goal /fibonacci example_interfaces/action/Fibonacci "{order: 7}" --feedback
 * }</pre>
 */
public class ActionsExample
{
   public static void main(String[] args) throws Exception
   {
      boolean serverOnly = Arrays.asList(args).contains("--server");

      try (ROS2Node serverNode = new ROS2Node("fibonacci_action_server"))
      {
         serverNode.createActionServer("/fibonacci", Fibonacci.TYPE, new ROS2ActionServerCallbacks<>()
         {
            @Override
            public ROS2GoalResponse handleGoal(UUID goalId, Fibonacci_Goal goal)
            {
               if (goal.getOrder() < 0)
               {
                  System.out.println("Server: rejecting negative order " + goal.getOrder());
                  return ROS2GoalResponse.REJECT;
               }
               System.out.println("Server: accepting goal order=" + goal.getOrder());
               return ROS2GoalResponse.ACCEPT_AND_EXECUTE;
            }

            @Override
            public ROS2CancelResponse handleCancel(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
            {
               System.out.println("Server: accepting cancel request for " + goalHandle.getGoalId());
               return ROS2CancelResponse.ACCEPT;
            }

            @Override
            public void handleAccepted(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
            {
               int order = goalHandle.getGoal().getOrder();
               Fibonacci_Feedback feedback = new Fibonacci_Feedback();
               IDLIntSequence seq = feedback.getSequence();
               seq.add(0);
               if (order >= 1)
               {
                  seq.add(1);
               }

               for (int i = 2; i <= order; i++)
               {
                  if (goalHandle.isCanceling())
                  {
                     Fibonacci_Result canceledResult = new Fibonacci_Result();
                     canceledResult.getSequence().set(seq);
                     goalHandle.canceled(canceledResult);
                     return;
                  }

                  seq.add(seq.get(i - 1) + seq.get(i - 2));
                  goalHandle.publishFeedback(feedback);

                  try
                  {
                     Thread.sleep(60);
                  }
                  catch (InterruptedException e)
                  {
                     Thread.currentThread().interrupt();
                     break;
                  }
               }

               Fibonacci_Result result = new Fibonacci_Result();
               result.getSequence().set(seq);
               goalHandle.succeed(result);
            }
         });

         if (serverOnly)
         {
            System.out.println("Action server /fibonacci ready. Press Ctrl+C to stop.");
            CountDownLatch stop = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "ActionsShutdown"));
            stop.await();
            return;
         }

         try (ROS2Node clientNode = new ROS2Node("fibonacci_action_client"))
         {
            ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client =
                  clientNode.createActionClient("/fibonacci", Fibonacci.TYPE);

            if (!client.waitForActionServer(5000))
            {
               throw new IllegalStateException("Action server /fibonacci not available within 5 s");
            }

            // 1. Goal rejected by handleGoal
            Fibonacci_Goal invalidGoal = new Fibonacci_Goal();
            invalidGoal.setOrder(-1);
            ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> rejectedHandle =
                  client.sendGoal(invalidGoal).get(5, TimeUnit.SECONDS);
            System.out.println("Client: invalid goal accepted=" + rejectedHandle.isAccepted());

            // 2. Normal execution with feedback streaming
            Fibonacci_Goal goal = new Fibonacci_Goal();
            goal.setOrder(7);
            ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> handle =
                  client.sendGoal(goal, (goalHandle, fb) ->
                        System.out.println("Client feedback: " + formatSequence(fb.getSequence())))
                        .get(5, TimeUnit.SECONDS);

            ROS2ActionResult<Fibonacci_Result> result = handle.getResultFuture().get(5, TimeUnit.SECONDS);
            System.out.println("Client result (" + result.getStatus() + "): " + formatSequence(result.getResult().getSequence()));

            // 3. Cooperative cancellation after receiving feedback
            CountDownLatch cancelTrigger = new CountDownLatch(2);
            Fibonacci_Goal longGoal = new Fibonacci_Goal();
            longGoal.setOrder(30);
            ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> cancelHandle =
                  client.sendGoal(longGoal, (goalHandle, fb) -> cancelTrigger.countDown())
                        .get(5, TimeUnit.SECONDS);

            cancelTrigger.await(5, TimeUnit.SECONDS);
            cancelHandle.cancel().get(5, TimeUnit.SECONDS);
            ROS2ActionResult<Fibonacci_Result> canceledResult = cancelHandle.getResultFuture().get(5, TimeUnit.SECONDS);
            System.out.println("Client canceled goal (" + canceledResult.getStatus() + "), partial sequence: "
                               + formatSequence(canceledResult.getResult().getSequence()));
         }
      }
   }

   private static String formatSequence(IDLIntSequence sequence)
   {
      int[] values = new int[sequence.size()];
      for (int i = 0; i < values.length; i++)
      {
         values[i] = sequence.get(i);
      }
      return Arrays.toString(values);
   }
}
