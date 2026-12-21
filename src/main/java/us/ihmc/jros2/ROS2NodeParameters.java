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

import rcl_interfaces.DescribeParameters;
import rcl_interfaces.GetParameterTypes;
import rcl_interfaces.GetParameters;
import rcl_interfaces.ListParameters;
import rcl_interfaces.ListParameters_Request;
import rcl_interfaces.Parameter;
import rcl_interfaces.ParameterDescriptor;
import rcl_interfaces.ParameterEvent;
import rcl_interfaces.ParameterValue;
import rcl_interfaces.SetParameters;
import rcl_interfaces.SetParametersAtomically;
import rcl_interfaces.SetParametersResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Manages parameters for a {@link ROS2Node}, following {@code rclcpp} semantics and exposing the standard
 * {@code rcl_interfaces} parameter services ({@code <fqn>/list_parameters}, {@code get_parameters},
 * {@code get_parameter_types}, {@code set_parameters}, {@code set_parameters_atomically}, {@code describe_parameters})
 * using {@link ROS2QoSProfile#PARAMETERS} and change events on {@code /parameter_events} using
 * {@link ROS2QoSProfile#PARAMETER_EVENTS}.
 * <p>
 * Parameter services and the events publisher are started lazily when the first parameter is declared so pub/sub-only
 * nodes incur zero extra DDS endpoints. Thread-safe.
 */
final class ROS2NodeParameters
{
   static final String PARAMETER_EVENTS_TOPIC = "/parameter_events";
   private static final String SEPARATOR = ".";

   private static final class Entry
   {
      final ROS2Parameter parameter;
      final ROS2ParameterDescriptor descriptor;

      Entry(ROS2Parameter parameter, ROS2ParameterDescriptor descriptor)
      {
         this.parameter = parameter;
         this.descriptor = descriptor;
      }
   }

   private final ROS2Node node;
   private final String fullyQualifiedNodeName;
   private final Map<String, Entry> parameters = new LinkedHashMap<>();
   private final List<ROS2ParameterCallback> callbacks = new CopyOnWriteArrayList<>();
   private final Object serviceInitLock = new Object();
   private volatile ROS2Publisher<ParameterEvent> eventPublisher;
   private boolean servicesStarted;

   ROS2NodeParameters(ROS2Node node)
   {
      this.node = node;
      fullyQualifiedNodeName = node.getFullyQualifiedName();
   }

   ROS2Parameter declare(String name, Object defaultValue, ROS2ParameterDescriptor descriptor)
   {
      checkName(name);
      ROS2Parameter parameter = ROS2Parameter.of(name, defaultValue);
      ROS2ParameterDescriptor effectiveDescriptor = descriptor == null ? ROS2ParameterDescriptor.DEFAULT : descriptor;

      synchronized (this)
      {
         if (parameters.containsKey(name))
         {
            throw new IllegalStateException("Parameter '" + name + "' has already been declared");
         }

         ROS2SetParametersResult callbackResult = runCallbacks(Collections.singletonList(parameter));
         if (!callbackResult.isSuccessful())
         {
            throw new IllegalArgumentException("Parameter '" + name + "' could not be set: " + callbackResult.getReason());
         }
      }

      ensureServicesStarted();

      synchronized (this)
      {
         if (parameters.containsKey(name))
         {
            throw new IllegalStateException("Parameter '" + name + "' has already been declared");
         }
         parameters.put(name, new Entry(parameter, effectiveDescriptor));
      }

      publishEvent(Collections.singletonList(parameter), Collections.emptyList(), Collections.emptyList());
      return parameter;
   }

   synchronized boolean has(String name)
   {
      return parameters.containsKey(name);
   }

   synchronized ROS2Parameter get(String name)
   {
      Entry entry = parameters.get(name);
      if (entry == null)
      {
         throw new IllegalStateException("Parameter '" + name + "' is not declared");
      }
      return entry.parameter;
   }

   synchronized List<ROS2Parameter> getAll()
   {
      List<ROS2Parameter> all = new ArrayList<>(parameters.size());
      for (Entry entry : parameters.values())
      {
         all.add(entry.parameter);
      }
      return all;
   }

   synchronized ROS2ParameterDescriptor describe(String name)
   {
      Entry entry = parameters.get(name);
      if (entry == null)
      {
         throw new IllegalStateException("Parameter '" + name + "' is not declared");
      }
      return entry.descriptor;
   }

   ROS2SetParametersResult set(List<ROS2Parameter> newParameters)
   {
      Objects.requireNonNull(newParameters, "parameters must not be null");
      if (newParameters.isEmpty())
      {
         return ROS2SetParametersResult.failure("parameter list cannot be empty, this might be due to set_parameters_atomically being called with an empty list.");
      }

      List<ROS2Parameter> changed = new ArrayList<>();
      List<ROS2Parameter> deleted = new ArrayList<>();

      synchronized (this)
      {
         // Validate all parameters before applying any change (atomic semantics)
         for (ROS2Parameter parameter : newParameters)
         {
            if (parameter == null)
            {
               return ROS2SetParametersResult.failure("parameter must not be null");
            }
            Entry entry = parameters.get(parameter.getName());
            if (entry == null)
            {
               return ROS2SetParametersResult.failure("parameter '" + parameter.getName() + "' cannot be set because it was not declared");
            }
            if (entry.descriptor.isReadOnly())
            {
               return ROS2SetParametersResult.failure("parameter '" + parameter.getName() + "' cannot be set because it is read-only");
            }
            if (parameter.getType() == ROS2ParameterType.NOT_SET)
            {
               if (!entry.descriptor.isDynamicTyping())
               {
                  return ROS2SetParametersResult.failure("cannot undeclare a statically typed parameter");
               }
            }
            else if (!entry.descriptor.isDynamicTyping() && entry.parameter.getType() != ROS2ParameterType.NOT_SET
                     && parameter.getType() != entry.parameter.getType())
            {
               return ROS2SetParametersResult.failure("Wrong parameter type, parameter {" + parameter.getName() + "} is of type {"
                                                      + entry.parameter.getType().getRosName() + "}, setting it to {" + parameter.getType().getRosName()
                                                      + "} is not allowed.");
            }
         }

         ROS2SetParametersResult callbackResult = runCallbacks(newParameters);
         if (!callbackResult.isSuccessful())
         {
            return callbackResult;
         }

         for (ROS2Parameter parameter : newParameters)
         {
            Entry entry = parameters.get(parameter.getName());
            if (entry == null)
            {
               continue;
            }
            if (parameter.getType() == ROS2ParameterType.NOT_SET)
            {
               parameters.remove(parameter.getName());
               deleted.add(entry.parameter);
            }
            else
            {
               parameters.put(parameter.getName(), new Entry(parameter, entry.descriptor));
               changed.add(parameter);
            }
         }
      }

      publishEvent(Collections.emptyList(), changed, deleted);
      return ROS2SetParametersResult.SUCCESS;
   }

   void undeclare(String name)
   {
      ROS2Parameter removed;
      synchronized (this)
      {
         Entry entry = parameters.get(name);
         if (entry == null)
         {
            throw new IllegalStateException("Parameter '" + name + "' is not declared");
         }
         if (entry.descriptor.isReadOnly())
         {
            throw new IllegalStateException("Cannot undeclare parameter '" + name + "' because it is read-only");
         }
         if (!entry.descriptor.isDynamicTyping())
         {
            throw new IllegalStateException("Cannot undeclare a statically typed parameter");
         }
         parameters.remove(name);
         removed = entry.parameter;
      }
      publishEvent(Collections.emptyList(), Collections.emptyList(), Collections.singletonList(removed));
   }

   void addCallback(ROS2ParameterCallback callback)
   {
      Objects.requireNonNull(callback, "callback must not be null");
      callbacks.add(callback);
   }

   boolean removeCallback(ROS2ParameterCallback callback)
   {
      return callbacks.remove(callback);
   }

   /**
    * Mirrors {@code rclcpp::NodeParameters::list_parameters}: matches names by prefix and '.' depth, and returns the
    * immediate parent prefix of each matched hierarchical name.
    */
   synchronized void list(List<String> prefixes, long depth, List<String> namesOut, List<String> prefixesOut)
   {
      boolean recursive = depth == ListParameters_Request.DEPTH_RECURSIVE;

      for (String name : parameters.keySet())
      {
         boolean matches;
         if (prefixes.isEmpty())
         {
            matches = recursive || countSeparators(name) < depth;
         }
         else
         {
            matches = false;
            for (String prefix : prefixes)
            {
               if (name.equals(prefix))
               {
                  matches = true;
               }
               else if (name.startsWith(prefix + SEPARATOR))
               {
                  matches = recursive || countSeparators(name.substring(prefix.length() + 1)) < depth;
               }
               if (matches)
               {
                  break;
               }
            }
         }

         if (matches)
         {
            namesOut.add(name);
            int lastSeparator = name.lastIndexOf(SEPARATOR);
            if (lastSeparator != -1)
            {
               String parentPrefix = name.substring(0, lastSeparator);
               if (!prefixesOut.contains(parentPrefix))
               {
                  prefixesOut.add(parentPrefix);
               }
            }
         }
      }
   }

   private static int countSeparators(String name)
   {
      int count = 0;
      for (int i = 0; i < name.length(); ++i)
      {
         if (name.charAt(i) == '.')
         {
            count++;
         }
      }
      return count;
   }

   private static void checkName(String name)
   {
      if (name == null || name.isEmpty())
      {
         throw new IllegalArgumentException("Parameter name must not be empty");
      }
   }

   private ROS2SetParametersResult runCallbacks(List<ROS2Parameter> proposed)
   {
      List<ROS2Parameter> view = Collections.unmodifiableList(proposed);
      for (ROS2ParameterCallback callback : callbacks)
      {
         ROS2SetParametersResult result;
         try
         {
            result = callback.onSetParameters(view);
         }
         catch (RuntimeException e)
         {
            return ROS2SetParametersResult.failure("parameter callback threw " + e);
         }
         if (result == null)
         {
            return ROS2SetParametersResult.failure("parameter callback returned null");
         }
         if (!result.isSuccessful())
         {
            return result;
         }
      }
      return ROS2SetParametersResult.SUCCESS;
   }

   private void ensureServicesStarted()
   {
      synchronized (serviceInitLock)
      {
         if (servicesStarted || node.isClosed())
         {
            return;
         }

         eventPublisher = node.createRawTopicPublisher(new ROS2Topic<>(PARAMETER_EVENTS_TOPIC, ParameterEvent.class, ROS2QoSProfile.PARAMETER_EVENTS),
                                                       ROS2QoSProfile.PARAMETER_EVENTS,
                                                       false);

         String prefix = fullyQualifiedNodeName + "/";
         node.createInternalService(prefix + "list_parameters", ListParameters.TYPE, (request, response) ->
         {
            List<String> requestedPrefixes = new ArrayList<>(request.getPrefixes().size());
            for (int i = 0; i < request.getPrefixes().size(); ++i)
            {
               requestedPrefixes.add(request.getPrefixes().getAsString(i));
            }
            List<String> names = new ArrayList<>();
            List<String> resultPrefixes = new ArrayList<>();
            list(requestedPrefixes, request.getDepth(), names, resultPrefixes);
            response.getResult().getNames().addAll(names);
            response.getResult().getPrefixes().addAll(resultPrefixes);
         }, null, ROS2QoSProfile.PARAMETERS);

         node.createInternalService(prefix + "get_parameters", GetParameters.TYPE, (request, response) ->
         {
            synchronized (this)
            {
               for (int i = 0; i < request.getNames().size(); ++i)
               {
                  Entry entry = parameters.get(request.getNames().getAsString(i));
                  ParameterValue value = response.getValues().add();
                  if (entry != null)
                  {
                     entry.parameter.toMessage(value);
                  }
               }
            }
         }, null, ROS2QoSProfile.PARAMETERS);

         node.createInternalService(prefix + "get_parameter_types", GetParameterTypes.TYPE, (request, response) ->
         {
            synchronized (this)
            {
               for (int i = 0; i < request.getNames().size(); ++i)
               {
                  Entry entry = parameters.get(request.getNames().getAsString(i));
                  response.getTypes().add(entry == null ? ROS2ParameterType.NOT_SET.getId() : entry.parameter.getType().getId());
               }
            }
         }, null, ROS2QoSProfile.PARAMETERS);

         node.createInternalService(prefix + "set_parameters", SetParameters.TYPE, (request, response) ->
         {
            for (Parameter parameter : request.getParameters())
            {
               ROS2SetParametersResult result = set(Collections.singletonList(ROS2Parameter.fromMessage(parameter.getNameAsString(), parameter.getValue())));
               SetParametersResult resultMessage = response.getResults().add();
               resultMessage.setSuccessful(result.isSuccessful());
               resultMessage.setReason(result.getReason());
            }
         }, null, ROS2QoSProfile.PARAMETERS);

         node.createInternalService(prefix + "set_parameters_atomically", SetParametersAtomically.TYPE, (request, response) ->
         {
            List<ROS2Parameter> proposed = new ArrayList<>(request.getParameters().size());
            for (Parameter parameter : request.getParameters())
            {
               proposed.add(ROS2Parameter.fromMessage(parameter.getNameAsString(), parameter.getValue()));
            }
            ROS2SetParametersResult result = set(proposed);
            response.getResult().setSuccessful(result.isSuccessful());
            response.getResult().setReason(result.getReason());
         }, null, ROS2QoSProfile.PARAMETERS);

         node.createInternalService(prefix + "describe_parameters", DescribeParameters.TYPE, (request, response) ->
         {
            synchronized (this)
            {
               if (request.getNames().size() == 0)
               {
                  for (Map.Entry<String, Entry> mapEntry : parameters.entrySet())
                  {
                     fillDescriptor(mapEntry.getKey(), mapEntry.getValue(), response.getDescriptors().add());
                  }
                  return;
               }
               for (int i = 0; i < request.getNames().size(); ++i)
               {
                  String name = request.getNames().getAsString(i);
                  fillDescriptor(name, parameters.get(name), response.getDescriptors().add());
               }
            }
         }, null, ROS2QoSProfile.PARAMETERS);

         servicesStarted = true;
      }
   }

   private void publishEvent(List<ROS2Parameter> added, List<ROS2Parameter> changed, List<ROS2Parameter> deleted)
   {
      ROS2Publisher<ParameterEvent> publisher = eventPublisher;
      if (publisher == null || publisher.isClosed())
      {
         return;
      }

      ParameterEvent event = new ParameterEvent();
      Instant now = Instant.now();
      event.getStamp().setSec((int) now.getEpochSecond());
      event.getStamp().setNanosec(now.getNano());
      event.setNode(fullyQualifiedNodeName);
      for (ROS2Parameter parameter : added)
      {
         parameter.toMessage(event.getNewParameters().add());
      }
      for (ROS2Parameter parameter : changed)
      {
         parameter.toMessage(event.getChangedParameters().add());
      }
      for (ROS2Parameter parameter : deleted)
      {
         parameter.toMessage(event.getDeletedParameters().add());
      }
      publisher.publish(event);
   }

   private static void fillDescriptor(String name, Entry entry, ParameterDescriptor descriptor)
   {
      descriptor.setName(name);
      if (entry != null)
      {
         descriptor.setType(entry.parameter.getType().getId());
         descriptor.setDescription(entry.descriptor.getDescription());
         descriptor.setAdditionalConstraints(entry.descriptor.getAdditionalConstraints());
         descriptor.setReadOnly(entry.descriptor.isReadOnly());
         descriptor.setDynamicTyping(entry.descriptor.isDynamicTyping());
      }
   }
}
