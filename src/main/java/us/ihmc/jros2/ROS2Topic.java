/*
 *  Copyright 2025 Florida Institute for Human and Machine Cognition (IHMC)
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


/**
 * Helper for describing a ROS 2 topic: its name, message type, and suggested QoS profile.
 * <p>
 * This is a jros2 convenience type for building topic definitions in Java. It is not a ROS 2
 * concept and has no counterpart in client libraries such as
 * <a href="https://docs.ros.org/en/humble/p/rclcpp/">rclcpp</a> or rclpy, where publishers and
 * subscribers are created from a topic name string and message type directly (for example,
 * {@code node->create_publisher<std_msgs::msg::String>("topic", qos)}). {@link ROS2Topic} exists
 * so callers can define topics once — including name, type, and QoS — and pass them to
 * {@link ROS2Node#createPublisher(ROS2Topic)} or {@link ROS2Node#createSubscription(ROS2Topic, ROS2SubscriptionCallback)}.
 * <p>
 * Names are composed of multiple tokens delimited by forward slashes ({@code /}).
 * This class provides methods for creating new {@link ROS2Topic} objects by
 * prepending, appending, or inserting tokens into the name of an existing topic object.
 * QoS is propagated through those transforms unless overridden with {@link #withQoS(ROS2QoSProfile)}.
 * <p>
 * Like in rclcpp, the name may be absolute ({@code /camera/image}), relative ({@code camera/image}, resolved against
 * the node namespace) or private ({@code ~/image}, resolved against the node's fully qualified name), and may use the
 * {@code {node}}, {@code {ns}} and {@code {namespace}} substitutions. Constructing a topic does not validate the name:
 * the name is expanded and validated with the ROS 2 rules when a {@link ROS2Node} creates a publisher or subscription
 * for it (see {@link ROS2Node#resolveTopicName(String)}), and the DDS topic name is then {@code "rt"} followed by the
 * fully qualified name.
 * <p>
 * The following is example usage for creating topics for a camera that provides color and depth images:
 * <pre> {@code
 * // Create a camera topic namespace
 * ROS2Topic<?> cameraTopic = new ROS2Topic<>("/camera1");
 *
 * // Create color and depth topic namespaces off of the camera topic
 * ROS2Topic<?> colorTopic = cameraTopic.appendedWith("color");
 * ROS2Topic<?> depthTopic = cameraTopic.appendedWith("depth");
 *
 * // Create base topics off of color and depth namespaces
 * ROS2Topic<Image> colorImageTopic = colorTopic.appendedWith("image_raw").withType(Image.class);
 * ROS2Topic<CameraInfo> colorInfoTopic = colorTopic.appendedWith("camera_info").withType(CameraInfo.class);
 * ROS2Topic<Image> depthImageTopic = depthTopic.appendedWith("image_raw").withType(Image.class);
 * ROS2Topic<CameraInfo> depthInfoTopic = depthTopic.appendedWith("camera_info").withType(CameraInfo.class);
 * } </pre>
 * To learn more about ROS topics, see:
 * <a href="https://design.ros2.org/articles/topic_and_service_names.html">Topic and Service name mapping to DDS - ROS 2 Design</a>
 */
public class ROS2Topic<T extends ROS2Message<T>>
{
   static
   {
      jros2.load();
   }

   private final Class<T> topicType;
   private final String topicName;
   private final int numberOfTokens;
   private final ROS2QoSProfile qosProfile;

   /**
    * Creates a blank topic with an empty name and no type.
    * <p>
    * This topic is not useful by itself.
    * Use the {@link #prependedWith(String)}, {@link #appendedWith(String)}, {@link #insert(int, String)}, and {@link #withType(Class)}
    * methods to create useful topics stemming from this one.
    */
   public ROS2Topic()
   {
      this(null);
   }

   /**
    * Creates a topic with a name and no type.
    *
    * @param topicName The topic name: absolute, relative or private ({@code ~/...}). It is validated against the
    *                  constraints set by ROS 2 when a node creates a publisher or subscription for it.
    *                  See the "ROS 2 Topic and Service Name Constraints" section in:
    *                  <a href="https://design.ros2.org/articles/topic_and_service_names.html">Topic and Service name mapping to DDS</a>
    */
   public ROS2Topic(String topicName)
   {
      this(topicName, null);
   }

   /**
    * Creates a topic with a name and type.
    *
    * @param topicName The topic name: absolute, relative or private ({@code ~/...}). It is validated against the
    *                  constraints set by ROS 2 when a node creates a publisher or subscription for it.
    *                  See the "ROS 2 Topic and Service Name Constraints" section in:
    *                  <a href="https://design.ros2.org/articles/topic_and_service_names.html">Topic and Service name mapping to DDS</a>
    * @param topicType The message type sent over this topic.
    */
   public ROS2Topic(String topicName, Class<T> topicType)
   {
      this(topicName, topicType, ROS2QoSProfile.DEFAULT);
   }

   /**
    * Creates a topic with a name, type, and QoS profile.
    *
    * @param topicName  The topic name.
    * @param topicType  The message type sent over this topic.
    * @param qosProfile The suggested QoS for publishers and subscriptions on this topic.
    */
   public ROS2Topic(String topicName, Class<T> topicType, ROS2QoSProfile qosProfile)
   {
      this.topicName = topicName == null ? "" : topicName;
      numberOfTokens = topicNameTokens(this.topicName).length;

      this.topicType = topicType;
      this.qosProfile = qosProfile != null ? qosProfile : ROS2QoSProfile.DEFAULT;
   }

   /**
    * Creates a copy of this topic with a token appended to this topic's name.
    * <p>
    * This method does not modify {@code this} object.
    *
    * @param token The token to append. Should not start or end with a {@code /}.
    * @return A new topic object with the token appended to this topic's name.
    */
   public ROS2Topic<T> appendedWith(String token)
   {
      if (token == null || token.isEmpty())
      {
         return new ROS2Topic<>(topicName, topicType, qosProfile);
      }

      return new ROS2Topic<>(topicName + "/" + token, topicType, qosProfile);
   }

   /**
    * Creates a copy of this topic with a token prepended to this topic's name.
    * <p>
    * This method does not modify {@code this} object.
    *
    * @param token The token to prepend. Should not start or end with a {@code /}.
    * @return A new topic object with the token prepended to this topic's name.
    */
   public ROS2Topic<T> prependedWith(String token)
   {
      if (token == null || token.isEmpty())
      {
         return new ROS2Topic<>(topicName, topicType, qosProfile);
      }

      String prepended = (topicName.isEmpty() || topicName.startsWith("/")) ? "/" + token + topicName : token + "/" + topicName;
      return new ROS2Topic<>(prepended, topicType, qosProfile);
   }

   /**
    * Creates a copy of this topic with a token inserted into this topic's name at the given position.
    * <p>
    * This method does not modify {@code this} object.
    *
    * @param position    The position to insert the token at. Can be in the range of {@code [0, numberOfTokens]}.
    *                    <p> If {@code position == 0}, the behavior is identical to calling {@link #prependedWith(String)}.
    *                    <p> If {@code position == numberOfTokens}, the behavior is identical to calling {@link #appendedWith(String)}.
    * @param token The token to insert. Should not start or end with a {@code /}.
    * @return A new topic object with the token inserted into this topic's name at the given position.
    */
   public ROS2Topic<T> insert(int position, String token)
   {
      // Ensure good position was given
      if (position < 0 || position > numberOfTokens)
      {
         throw new IllegalArgumentException("Position must be in the range [0, numberOfTokens]");
      }

      // If inserting nothing, we can return early
      if (token == null || token.isEmpty())
      {
         return new ROS2Topic<>(topicName, topicType, qosProfile);
      }

      // Faster options for some insertion positions
      if (position == 0)
      {
         return prependedWith(token);
      }
      else if (position == numberOfTokens)
      {
         return appendedWith(token);
      }

      String[] tokens = topicNameTokens(topicName); // Array of existing tokens

      String[] newTokens = new String[tokens.length + 1]; // Array where we'll store new tokens
      for (int insert = 0, read = 0; insert < newTokens.length; ++insert)
      {
         if (insert == position) // If we're at the insertion position, insert the passed in token
         {
            newTokens[insert] = token;
         }
         else // Not at insertion position. Just copy values over.
         {
            newTokens[insert] = tokens[read++];
         }
      }

      String prefix = topicName.startsWith("/") ? "/" : "";
      return new ROS2Topic<>(prefix + String.join("/", newTokens), getType(), qosProfile);
   }

   private static String[] topicNameTokens(String name)
   {
      String withoutLeadingSlash = name.startsWith("/") ? name.substring(1) : name;
      if (withoutLeadingSlash.isEmpty())
      {
         return new String[0];
      }
      return withoutLeadingSlash.split("/");
   }

   /**
    * Creates a copy of this topic with the given type.
    *
    * @param topicType The topic type of the copy.
    * @param <U>       Type of messages sent over the topic.
    * @return A new topic object with the given type.
    */
   public <U extends ROS2Message<U>> ROS2Topic<U> withType(Class<U> topicType)
   {
      assert topicType != null;

      return new ROS2Topic<>(topicName, topicType, qosProfile);
   }

   /**
    * Creates a copy of this topic with the given QoS profile.
    *
    * @param qosProfile The suggested QoS for publishers and subscriptions on this topic.
    * @return A new topic object with the given QoS profile.
    */
   public ROS2Topic<T> withQoS(ROS2QoSProfile qosProfile)
   {
      return new ROS2Topic<>(topicName, topicType, qosProfile);
   }

   /**
    * @return This topic's name.
    */
   public String getName()
   {
      return topicName;
   }

   /**
    * @return The number of tokens in this topic's name. Tokens are separated by {@code /}.
    */
   public int numberOfTokens()
   {
      return numberOfTokens;
   }

   /**
    * @return The type of messages sent over this topic.
    */
   public Class<T> getType()
   {
      return topicType;
   }

   /**
    * @return The suggested QoS for publishers and subscriptions on this topic.
    */
   public ROS2QoSProfile getQoS()
   {
      return qosProfile;
   }
}
