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

import action_msgs.CancelGoal_Response;
import example_interfaces.Fibonacci;
import example_interfaces.Fibonacci_Feedback;
import example_interfaces.Fibonacci_Goal;
import example_interfaces.Fibonacci_Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

public class ROS2ActionTest
{
   private static final long TIMEOUT_MS = 10000;

   @Test
   @Timeout(30)
   public void testFibonacciGoalFeedbackAndSuccess() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("fib_server", ROS2NodeOptions.defaults().namespace("/demo"));
           ROS2Node clientNode = new ROS2Node("fib_client", ROS2NodeOptions.defaults().namespace("/demo")))
      {
         ROS2ActionServer<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> server =
               serverNode.createActionServer("fibonacci", Fibonacci.TYPE, goalHandle ->
               {
                  int order = goalHandle.getGoal().getOrder();
                  Fibonacci_Feedback feedback = new Fibonacci_Feedback();
                  feedback.getSequence().add(0);
                  feedback.getSequence().add(1);
                  goalHandle.publishFeedback(feedback);

                  for (int i = 2; i < order; ++i)
                  {
                     int next = feedback.getSequence().get(i - 1) + feedback.getSequence().get(i - 2);
                     feedback.getSequence().add(next);
                     goalHandle.publishFeedback(feedback);
                  }

                  Fibonacci_Result result = new Fibonacci_Result();
                  result.getSequence().set(feedback.getSequence());
                  goalHandle.succeed(result);
               });
         assertEquals("/demo/fibonacci", server.getActionName());
         assertEquals(1, serverNode.getActionServers().size());

         ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client = clientNode.createActionClient("fibonacci", Fibonacci.TYPE);
         assertEquals("/demo/fibonacci", client.getActionName());
         assertEquals(1, clientNode.getActionClients().size());
         assertTrue(client.waitForActionServer(TIMEOUT_MS));
         assertTrue(client.isActionServerReady());

         List<Integer> feedbackSizes = Collections.synchronizedList(new ArrayList<>());
         Fibonacci_Goal goal = new Fibonacci_Goal();
         goal.setOrder(6);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> handle =
               client.sendGoal(goal, (h, fb) -> feedbackSizes.add(fb.getSequence().size())).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(handle.isAccepted());
         assertTrue(handle.getAcceptedTimeNanos() > 0);

         ROS2ActionResult<Fibonacci_Result> actionResult = handle.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(ROS2GoalStatus.SUCCEEDED, actionResult.getStatus());
         assertEquals(ROS2GoalStatus.SUCCEEDED, handle.getStatus());
         assertEquals(6, actionResult.getResult().getSequence().size());
         assertEquals(5, actionResult.getResult().getSequence().get(5)); // 0, 1, 1, 2, 3, 5
         assertFalse(feedbackSizes.isEmpty());

         assertTrue(serverNode.destroyActionServer(server));
         assertFalse(serverNode.destroyActionServer(server));
         assertTrue(server.isClosed());
         assertTrue(clientNode.destroyActionClient(client));
         assertFalse(clientNode.destroyActionClient(client));
         assertTrue(client.isClosed());
      }
   }

   @Test
   @Timeout(30)
   public void testRejectDeferAbortAndStateTransitions() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("state_srv");
           ROS2Node clientNode = new ROS2Node("state_cli"))
      {
         ROS2ActionServer<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> server =
               serverNode.createActionServer("/state_fib", Fibonacci.TYPE, new ROS2ActionServerCallbacks<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback>()
               {
                  @Override
                  public ROS2GoalResponse handleGoal(UUID goalId, Fibonacci_Goal goal)
                  {
                     if (goal.getOrder() < 0)
                        return ROS2GoalResponse.REJECT;
                     if (goal.getOrder() == 0)
                        return ROS2GoalResponse.ACCEPT_AND_DEFER;
                     return ROS2GoalResponse.ACCEPT_AND_EXECUTE;
                  }

                  @Override
                  public void handleAccepted(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
                  {
                     if (goalHandle.getGoal().getOrder() == 0)
                     {
                        assertEquals(ROS2GoalStatus.ACCEPTED, goalHandle.getStatus());
                        assertTrue(goalHandle.isActive());
                        assertFalse(goalHandle.isExecuting());
                        // Cannot succeed directly from ACCEPTED
                        assertThrows(IllegalStateException.class, () -> goalHandle.succeed(new Fibonacci_Result()));
                        goalHandle.execute();
                        assertTrue(goalHandle.isExecuting());
                        goalHandle.succeed(new Fibonacci_Result());
                     }
                     else
                     {
                        // Cannot cancel without entering CANCELING
                        assertThrows(IllegalStateException.class, () -> goalHandle.canceled(new Fibonacci_Result()));
                        Fibonacci_Result result = new Fibonacci_Result();
                        result.getSequence().add(-1);
                        goalHandle.abort(result);
                     }
                  }
               });

         ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client = clientNode.createActionClient("/state_fib", Fibonacci.TYPE);
         assertTrue(client.waitForActionServer(TIMEOUT_MS));

         // Rejected goal
         Fibonacci_Goal rejectGoal = new Fibonacci_Goal();
         rejectGoal.setOrder(-1);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> rejected = client.sendGoal(rejectGoal).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertFalse(rejected.isAccepted());
         ROS2ActionResult<Fibonacci_Result> rejectedRes = rejected.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(ROS2GoalStatus.UNKNOWN, rejectedRes.getStatus());
         assertNull(rejectedRes.getResult());

         // Deferred goal
         Fibonacci_Goal deferGoal = new Fibonacci_Goal();
         deferGoal.setOrder(0);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> deferred = client.sendGoal(deferGoal).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(deferred.isAccepted());
         assertEquals(ROS2GoalStatus.SUCCEEDED, deferred.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getStatus());

         // Aborted goal
         Fibonacci_Goal abortGoal = new Fibonacci_Goal();
         abortGoal.setOrder(1);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> aborted = client.sendGoal(abortGoal).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         ROS2ActionResult<Fibonacci_Result> abortedRes = aborted.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(ROS2GoalStatus.ABORTED, abortedRes.getStatus());
         assertEquals(-1, abortedRes.getResult().getSequence().get(0));

         // Cancel already terminated goal -> ERROR_GOAL_TERMINATED
         CancelGoal_Response termCancel = aborted.cancel().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_GOAL_TERMINATED, termCancel.getReturnCode());

         // Goal expiration
         server.setResultTimeout(1, TimeUnit.MILLISECONDS);
         Thread.sleep(20);
         assertTrue(server.getGoals().isEmpty());

         // Cancel expired/unknown goal -> ERROR_UNKNOWN_GOAL_ID
         CancelGoal_Response unknownCancel = aborted.cancel().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_UNKNOWN_GOAL_ID, unknownCancel.getReturnCode());
      }
   }

   @Test
   @Timeout(30)
   public void testCancelAcceptRejectAndCancelAll() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("cancel_srv");
           ROS2Node clientNode = new ROS2Node("cancel_cli"))
      {
         AtomicBoolean acceptCancel = new AtomicBoolean(false);
         CountDownLatch started = new CountDownLatch(1);
         serverNode.createActionServer("/cancel_fib", Fibonacci.TYPE, new ROS2ActionServerCallbacks<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback>()
         {
            @Override
            public ROS2CancelResponse handleCancel(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
            {
               return acceptCancel.get() ? ROS2CancelResponse.ACCEPT : ROS2CancelResponse.REJECT;
            }

            @Override
            public void handleAccepted(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
            {
               started.countDown();
               long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
               while (!goalHandle.isCanceling() && System.nanoTime() < deadline)
               {
                  try
                  {
                     Thread.sleep(5);
                  }
                  catch (InterruptedException e)
                  {
                     return;
                  }
               }
               if (goalHandle.isCanceling())
               {
                  goalHandle.canceled(new Fibonacci_Result());
               }
            }
         });

         ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client = clientNode.createActionClient("/cancel_fib", Fibonacci.TYPE);
         assertTrue(client.waitForActionServer(TIMEOUT_MS));

         Fibonacci_Goal goal = new Fibonacci_Goal();
         goal.setOrder(100);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> handle = client.sendGoal(goal).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(started.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));

         // First cancel rejected
         CancelGoal_Response rejectRes = handle.cancel().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_REJECTED, rejectRes.getReturnCode());
         assertEquals(0, rejectRes.getGoalsCanceling().size());

         // Now accept cancel via cancelAllGoals
         acceptCancel.set(true);
         CancelGoal_Response acceptRes = client.cancelAllGoals().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_NONE, acceptRes.getReturnCode());
         assertEquals(1, acceptRes.getGoalsCanceling().size());
         assertEquals(ROS2GoalStatus.CANCELED, handle.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getStatus());
      }
   }

   @Test
   @Timeout(30)
   public void testActionClientCloseCancelsActiveGoalsAndValidation() throws Exception
   {
      try (ROS2Node serverNode = new ROS2Node("close_act_srv");
           ROS2Node clientNode = new ROS2Node("close_act_cli"))
      {
         CountDownLatch started = new CountDownLatch(1);
         serverNode.createActionServer("/close_fib", Fibonacci.TYPE, handle ->
         {
            started.countDown();
            try
            {
               Thread.sleep(10_000);
            }
            catch (InterruptedException ignored)
            {
            }
         });

         ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client = clientNode.createActionClient("/close_fib", Fibonacci.TYPE);
         assertTrue(client.waitForActionServer(TIMEOUT_MS));
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> handle = client.sendGoal(new Fibonacci_Goal()).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(started.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));

         assertTrue(clientNode.destroyActionClient(client));
         assertThrows(CancellationException.class, () -> handle.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS));
         assertThrows(ExecutionException.class, () -> client.sendGoal(new Fibonacci_Goal()).get(TIMEOUT_MS, TimeUnit.MILLISECONDS));
         assertFalse(client.waitForActionServer(50));

         assertThrows(IllegalArgumentException.class, () -> serverNode.createActionServer("/a", null, h -> {}));
         assertThrows(IllegalArgumentException.class, () -> serverNode.createActionServer("/a", Fibonacci.TYPE, null));
         assertThrows(IllegalArgumentException.class, () -> clientNode.createActionClient("/a", null));
         assertFalse(serverNode.destroyActionServer(null));
         assertFalse(clientNode.destroyActionClient(null));
         assertEquals(ROS2GoalStatus.UNKNOWN, ROS2GoalStatus.fromId((byte) 99));
         assertEquals(ROS2GoalStatus.UNKNOWN, ROS2GoalStatus.fromId((byte) -1));
         for (ROS2GoalStatus s : ROS2GoalStatus.values())
         {
            assertEquals(s, ROS2GoalStatus.fromId(s.getId()));
         }
         assertTrue(ROS2GoalStatus.SUCCEEDED.isTerminal());
         assertTrue(ROS2GoalStatus.CANCELED.isTerminal());
         assertTrue(ROS2GoalStatus.ABORTED.isTerminal());
         assertFalse(ROS2GoalStatus.EXECUTING.isTerminal());
         assertTrue(ROS2GoalStatus.ACCEPTED.isActive());
         assertTrue(ROS2GoalStatus.EXECUTING.isActive());
         assertTrue(ROS2GoalStatus.CANCELING.isActive());
         assertFalse(ROS2GoalStatus.SUCCEEDED.isActive());
      }
   }

   @Test
   @Timeout(30)
   public void testCancelGoalsBeforeAndCallbackExceptionsAndAsyncNode() throws Exception
   {
      try (AsyncROS2Node serverNode = new AsyncROS2Node("act_edge_srv");
           AsyncROS2Node clientNode = new AsyncROS2Node("act_edge_cli"))
      {
         CountDownLatch started = new CountDownLatch(2);
         ROS2ActionServer<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> server =
               serverNode.createActionServer("/edge_fib", Fibonacci.TYPE, new ROS2ActionServerCallbacks<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback>()
               {
                  @Override
                  public ROS2GoalResponse handleGoal(UUID goalId, Fibonacci_Goal goal)
                  {
                     if (goal.getOrder() == -99)
                        throw new RuntimeException("goal check boom");
                     return ROS2GoalResponse.ACCEPT_AND_EXECUTE;
                  }

                  @Override
                  public ROS2CancelResponse handleCancel(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
                  {
                     if (goalHandle.getGoal().getOrder() == 999)
                        throw new RuntimeException("cancel check boom");
                     return ROS2CancelResponse.ACCEPT;
                  }

                  @Override
                  public void handleAccepted(ROS2ServerGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> goalHandle)
                  {
                     if (goalHandle.getGoal().getOrder() == -50)
                        throw new RuntimeException("exec boom");
                     started.countDown();
                     long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                     while (!goalHandle.isCanceling() && System.nanoTime() < deadline)
                     {
                        try
                        {
                           Thread.sleep(5);
                        }
                        catch (InterruptedException e)
                        {
                           return;
                        }
                     }
                     if (goalHandle.isCanceling())
                        goalHandle.canceled(new Fibonacci_Result());
                  }
               });
         assertThrows(IllegalArgumentException.class, () -> server.setResultTimeout(-1, TimeUnit.SECONDS));

         ROS2ActionClient<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> client = clientNode.createActionClient("/edge_fib", Fibonacci.TYPE);
         assertTrue(client.waitForActionServer(TIMEOUT_MS));
         assertTrue(client.waitForActionServer(0));
         assertThrows(NullPointerException.class, () -> client.sendGoal(null));

         // Exception in handleGoal -> rejected cleanly
         Fibonacci_Goal bad = new Fibonacci_Goal();
         bad.setOrder(-99);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> rejected = client.sendGoal(bad).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertFalse(rejected.isAccepted());

         // Two goals separated in time; cancel only the first via cancelGoalsBefore
         Fibonacci_Goal g1 = new Fibonacci_Goal();
         g1.setOrder(10);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> h1 = client.sendGoal(g1).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         Thread.sleep(25);
         long cutoffNanos = ROS2ActionType.nowNanos();
         Thread.sleep(25);
         Fibonacci_Goal g2 = new Fibonacci_Goal();
         g2.setOrder(999);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> h2 = client.sendGoal(g2).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(started.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));

         CancelGoal_Response beforeRes = client.cancelGoalsBefore(cutoffNanos).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_NONE, beforeRes.getReturnCode());
         assertEquals(1, beforeRes.getGoalsCanceling().size());
         assertEquals(ROS2GoalStatus.CANCELED, h1.getResultFuture().get(TIMEOUT_MS, TimeUnit.MILLISECONDS).getStatus());

         // Exception in handleCancel -> rejected cleanly
         CancelGoal_Response boomCancel = h2.cancel().get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertEquals(CancelGoal_Response.ERROR_REJECTED, boomCancel.getReturnCode());

         // Exception in handleAccepted & feedback callback exception are logged without breaking server/client
         Fibonacci_Goal execBoom = new Fibonacci_Goal();
         execBoom.setOrder(-50);
         ROS2ClientGoalHandle<Fibonacci_Goal, Fibonacci_Result, Fibonacci_Feedback> hBoom = client.sendGoal(execBoom, (h, fb) ->
         {
            throw new RuntimeException("fb boom");
         }).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
         assertTrue(hBoom.isAccepted());
         assertNotNull(hBoom.getGoalId());
         assertFalse(server.getGoals().isEmpty());
      }

      // Closed node returns null for action server/client
      ROS2Node closedNode = new ROS2Node("closed_act");
      closedNode.close();
      assertNull(closedNode.createActionServer("/closed", Fibonacci.TYPE, h -> {}));
      assertNull(closedNode.createActionClient("/closed", Fibonacci.TYPE));
   }
}
