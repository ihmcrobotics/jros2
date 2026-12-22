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

import java.util.List;

/**
 * Validation callback invoked before ROS 2 parameters are declared or changed.
 * Return {@link ROS2SetParametersResult#SUCCESS} to accept the change, or {@link ROS2SetParametersResult#failure(String)}
 * to reject it.
 */
@FunctionalInterface
public interface ROS2ParameterCallback
{
   ROS2SetParametersResult onSetParameters(List<ROS2Parameter> parameters);
}
