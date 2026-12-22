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

/**
 * Callback invoked by a {@link ROS2Service} when a request arrives.
 * <p>
 * Populate {@code response} before returning; both {@code request} and {@code response} are reused across calls, so
 * copy any data that must outlive the callback.
 */
@FunctionalInterface
public interface ROS2ServiceCallback<Req extends ROS2Message<Req>, Res extends ROS2Message<Res>>
{
   void onRequest(Req request, Res response);
}
