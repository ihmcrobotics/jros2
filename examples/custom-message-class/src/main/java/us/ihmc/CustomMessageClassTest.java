package us.ihmc;

import my_interfaces.ComputeCentroid;
import my_interfaces.ComputeCentroid_Request;
import my_interfaces.ComputeCentroid_Response;
import my_interfaces.MovePoint;
import my_interfaces.MovePoint_Feedback;
import my_interfaces.MovePoint_Goal;
import my_interfaces.MovePoint_Result;
import my_interfaces.MyPoint3DList;
import us.ihmc.jros2.ROS2ActionClient;
import us.ihmc.jros2.ROS2ActionResult;
import us.ihmc.jros2.ROS2Client;
import us.ihmc.jros2.ROS2ClientGoalHandle;
import us.ihmc.jros2.ROS2GoalStatus;
import us.ihmc.jros2.ROS2Node;
import us.ihmc.jros2.ROS2Publisher;
import us.ihmc.jros2.ROS2Topic;

import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Demonstrates custom ROS 2 interfaces generated with {@code us.ihmc.jros2.generator}:
 * <ul>
 *    <li>A hand-written {@link MyPoint3DMessage} adapter mapped via {@code typeToClass} in {@code build.gradle.kts}</li>
 *    <li>A generated message ({@link MyPoint3DList}) referencing the custom type and a bundled ROS 2 type</li>
 *    <li>A generated service ({@link ComputeCentroid}) using the custom type</li>
 *    <li>A generated action ({@link MovePoint}) using the custom type</li>
 * </ul>
 */
public class CustomMessageClassTest
{
   public static void main(String[] args) throws Exception
   {
      System.setProperty("fastdds.intraprocess.delivery", "true");

      final MyPoint3D[] points = points();

      try (ROS2Node node = new ROS2Node("custom_interfaces_node"))
      {
         // 1. Custom message pub/sub
         CountDownLatch received = new CountDownLatch(1);
         ROS2Topic<MyPoint3DList> pointListTopic = new ROS2Topic<>("/point_list", MyPoint3DList.class);

         node.createSubscription(pointListTopic, reader ->
         {
            MyPoint3DList pointList = reader.read();
            if (pointList == null)
            {
               return;
            }

            for (int i = 0; i < pointList.getPointList().size(); i++)
            {
               MyPoint3D point = pointList.getPointList().get(i).getSrc();
               if (!points[i].equals(point))
               {
                  throw new RuntimeException("Mismatched data at index " + i);
               }
            }

            System.out.println("Custom message OK: received " + pointList.getPointList().size() + " matching points.");
            received.countDown();
         });

         ROS2Publisher<MyPoint3DList> publisher = node.createPublisher(pointListTopic);
         MyPoint3DList pointList = new MyPoint3DList();
         for (MyPoint3D point : points)
         {
            pointList.getPointList().add(new MyPoint3DMessage(point));
         }

         if (!publisher.waitForSubscription(5000))
         {
            throw new IllegalStateException("Subscription did not match within 5 s");
         }
         publisher.publish(pointList);

         if (!received.await(5, TimeUnit.SECONDS))
         {
            throw new IllegalStateException("No message received within 5 s");
         }

         // 2. Custom service (my_interfaces/srv/ComputeCentroid)
         node.createService("/compute_centroid", ComputeCentroid.TYPE, (request, response) ->
         {
            double sx = 0.0, sy = 0.0, sz = 0.0;
            int n = request.getPoints().size();
            for (int i = 0; i < n; i++)
            {
               MyPoint3D p = request.getPoints().get(i).getSrc();
               sx += p.getX();
               sy += p.getY();
               sz += p.getZ();
            }
            MyPoint3D centroid = response.getCentroid().getSrc();
            centroid.setX(n > 0 ? sx / n : 0.0);
            centroid.setY(n > 0 ? sy / n : 0.0);
            centroid.setZ(n > 0 ? sz / n : 0.0);
         });

         ROS2Client<ComputeCentroid_Request, ComputeCentroid_Response> client = node.createClient("/compute_centroid", ComputeCentroid.TYPE);
         if (!client.waitForService(5000))
         {
            throw new IllegalStateException("ComputeCentroid service not available within 5 s");
         }

         ComputeCentroid_Request srvRequest = new ComputeCentroid_Request();
         for (MyPoint3D point : points)
         {
            srvRequest.getPoints().add(new MyPoint3DMessage(point));
         }
         ComputeCentroid_Response srvResponse = client.sendRequest(srvRequest).get(5, TimeUnit.SECONDS);
         MyPoint3D centroid = srvResponse.getCentroid().getSrc();
         System.out.printf("Custom service OK: centroid = (%.3f, %.3f, %.3f)%n", centroid.getX(), centroid.getY(), centroid.getZ());

         // 3. Custom action (my_interfaces/action/MovePoint)
         node.createActionServer("/move_point", MovePoint.TYPE, goalHandle ->
         {
            MyPoint3D target = goalHandle.getGoal().getTarget().getSrc();
            int steps = Math.max(1, goalHandle.getGoal().getSteps());
            MovePoint_Feedback feedback = new MovePoint_Feedback();
            for (int step = 1; step <= steps; step++)
            {
               double alpha = (double) step / steps;
               feedback.setStep(step);
               feedback.getCurrent().getSrc().setX(target.getX() * alpha);
               feedback.getCurrent().getSrc().setY(target.getY() * alpha);
               feedback.getCurrent().getSrc().setZ(target.getZ() * alpha);
               goalHandle.publishFeedback(feedback);
            }
            MovePoint_Result result = new MovePoint_Result();
            result.getFinalPoint().getSrc().set(target);
            goalHandle.succeed(result);
         });

         ROS2ActionClient<MovePoint_Goal, MovePoint_Result, MovePoint_Feedback> actionClient = node.createActionClient("/move_point", MovePoint.TYPE);
         if (!actionClient.waitForActionServer(5000))
         {
            throw new IllegalStateException("MovePoint action server not available within 5 s");
         }

         MovePoint_Goal goal = new MovePoint_Goal();
         goal.getTarget().getSrc().set(centroid);
         goal.setSteps(3);

         ROS2ClientGoalHandle<MovePoint_Goal, MovePoint_Result, MovePoint_Feedback> goalHandle =
               actionClient.sendGoal(goal, (handle, fb) ->
                     System.out.printf("  MovePoint feedback step %d/%d -> (%.3f, %.3f, %.3f)%n",
                                       fb.getStep(), goal.getSteps(),
                                       fb.getCurrent().getSrc().getX(),
                                       fb.getCurrent().getSrc().getY(),
                                       fb.getCurrent().getSrc().getZ()))
                           .get(5, TimeUnit.SECONDS);

         ROS2ActionResult<MovePoint_Result> actionResult = goalHandle.getResultFuture().get(5, TimeUnit.SECONDS);
         if (actionResult.getStatus() != ROS2GoalStatus.SUCCEEDED || !centroid.equals(actionResult.getResult().getFinalPoint().getSrc()))
         {
            throw new IllegalStateException("Unexpected MovePoint action result: " + actionResult.getStatus());
         }
         System.out.println("Custom action OK: reached centroid with status " + actionResult.getStatus());
      }
   }

   private static MyPoint3D[] points()
   {
      MyPoint3D[] points = new MyPoint3D[100];

      Random random = new Random(42);

      for (int i = 0; i < points.length; i++)
      {
         MyPoint3D point = new MyPoint3D();

         point.setX(random.nextDouble());
         point.setY(random.nextDouble());
         point.setZ(random.nextDouble());

         points[i] = point;
      }

      return points;
   }
}
