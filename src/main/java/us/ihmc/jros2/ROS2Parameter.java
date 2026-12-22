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

import rcl_interfaces.Parameter;
import rcl_interfaces.ParameterValue;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Immutable ROS 2 parameter: a name, {@link ROS2ParameterType}, and value.
 * <p>
 * Canonical value types are {@code Boolean}, {@code Long}, {@code Double}, {@code String}, {@code byte[]},
 * {@code boolean[]}, {@code long[]}, {@code double[]}, and {@code String[]}. {@link #of(String, Object)} also accepts
 * {@code Integer}, {@code Short}, {@code Byte}, {@code Float}, {@code int[]}, {@code float[]}, {@link CharSequence},
 * and homogeneous {@link List}s. Arrays are defensively copied on construction and access.
 */
public final class ROS2Parameter
{
   private final String name;
   private final ROS2ParameterType type;
   private final Object value;

   private ROS2Parameter(String name, ROS2ParameterType type, Object value)
   {
      this.name = Objects.requireNonNull(name, "name must not be null");
      this.type = type;
      this.value = value;
   }

   public static ROS2Parameter of(String name, Object value)
   {
      if (value == null)
         return new ROS2Parameter(name, ROS2ParameterType.NOT_SET, null);
      if (value instanceof Boolean)
         return new ROS2Parameter(name, ROS2ParameterType.BOOL, value);
      if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte)
         return new ROS2Parameter(name, ROS2ParameterType.INTEGER, ((Number) value).longValue());
      if (value instanceof Double || value instanceof Float)
         return new ROS2Parameter(name, ROS2ParameterType.DOUBLE, ((Number) value).doubleValue());
      if (value instanceof CharSequence)
         return new ROS2Parameter(name, ROS2ParameterType.STRING, value.toString());
      if (value instanceof byte[])
         return new ROS2Parameter(name, ROS2ParameterType.BYTE_ARRAY, ((byte[]) value).clone());
      if (value instanceof boolean[])
         return new ROS2Parameter(name, ROS2ParameterType.BOOL_ARRAY, ((boolean[]) value).clone());
      if (value instanceof long[])
         return new ROS2Parameter(name, ROS2ParameterType.INTEGER_ARRAY, ((long[]) value).clone());
      if (value instanceof int[])
      {
         int[] ints = (int[]) value;
         long[] longs = new long[ints.length];
         for (int i = 0; i < ints.length; ++i)
            longs[i] = ints[i];
         return new ROS2Parameter(name, ROS2ParameterType.INTEGER_ARRAY, longs);
      }
      if (value instanceof double[])
         return new ROS2Parameter(name, ROS2ParameterType.DOUBLE_ARRAY, ((double[]) value).clone());
      if (value instanceof float[])
      {
         float[] floats = (float[]) value;
         double[] doubles = new double[floats.length];
         for (int i = 0; i < floats.length; ++i)
            doubles[i] = floats[i];
         return new ROS2Parameter(name, ROS2ParameterType.DOUBLE_ARRAY, doubles);
      }
      if (value instanceof String[])
      {
         String[] copy = ((String[]) value).clone();
         for (String s : copy)
         {
            if (s == null)
            {
               throw new IllegalArgumentException("String array elements of parameter '" + name + "' must not be null");
            }
         }
         return new ROS2Parameter(name, ROS2ParameterType.STRING_ARRAY, copy);
      }
      if (value instanceof List<?>)
         return ofList(name, (List<?>) value);

      throw new IllegalArgumentException("Unsupported parameter value type for '" + name + "': " + value.getClass().getName());
   }

   private static ROS2Parameter ofList(String name, List<?> list)
   {
      if (list.isEmpty())
      {
         throw new IllegalArgumentException("Cannot infer the type of parameter '" + name + "' from an empty list; use a typed array");
      }

      Object first = list.get(0);
      try
      {
         if (first instanceof Boolean)
         {
            boolean[] values = new boolean[list.size()];
            for (int i = 0; i < values.length; ++i)
               values[i] = (Boolean) list.get(i);
            return new ROS2Parameter(name, ROS2ParameterType.BOOL_ARRAY, values);
         }
         if (first instanceof Long || first instanceof Integer || first instanceof Short || first instanceof Byte)
         {
            long[] values = new long[list.size()];
            for (int i = 0; i < values.length; ++i)
               values[i] = ((Number) list.get(i)).longValue();
            return new ROS2Parameter(name, ROS2ParameterType.INTEGER_ARRAY, values);
         }
         if (first instanceof Double || first instanceof Float)
         {
            double[] values = new double[list.size()];
            for (int i = 0; i < values.length; ++i)
               values[i] = ((Number) list.get(i)).doubleValue();
            return new ROS2Parameter(name, ROS2ParameterType.DOUBLE_ARRAY, values);
         }
         if (first instanceof CharSequence)
         {
            String[] values = new String[list.size()];
            for (int i = 0; i < values.length; ++i)
               values[i] = ((CharSequence) list.get(i)).toString();
            return new ROS2Parameter(name, ROS2ParameterType.STRING_ARRAY, values);
         }
      }
      catch (ClassCastException | NullPointerException e)
      {
         throw new IllegalArgumentException("List elements of parameter '" + name + "' must all have the same non-null type", e);
      }

      throw new IllegalArgumentException("Unsupported list element type for parameter '" + name + "': " + (first == null ? "null" : first.getClass().getName()));
   }

   static ROS2Parameter fromMessage(String name, ParameterValue message)
   {
      ROS2ParameterType type = ROS2ParameterType.fromId(message.getType());
      switch (type)
      {
         case NOT_SET:
            return new ROS2Parameter(name, type, null);
         case BOOL:
            return new ROS2Parameter(name, type, message.getBoolValue());
         case INTEGER:
            return new ROS2Parameter(name, type, message.getIntegerValue());
         case DOUBLE:
            return new ROS2Parameter(name, type, message.getDoubleValue());
         case STRING:
            return new ROS2Parameter(name, type, message.getStringValueAsString());
         case BYTE_ARRAY:
         {
            byte[] array = new byte[message.getByteArrayValue().size()];
            for (int i = 0; i < array.length; ++i)
               array[i] = message.getByteArrayValue().get(i);
            return new ROS2Parameter(name, type, array);
         }
         case BOOL_ARRAY:
         {
            boolean[] array = new boolean[message.getBoolArrayValue().size()];
            for (int i = 0; i < array.length; ++i)
               array[i] = message.getBoolArrayValue().get(i);
            return new ROS2Parameter(name, type, array);
         }
         case INTEGER_ARRAY:
         {
            long[] array = new long[message.getIntegerArrayValue().size()];
            for (int i = 0; i < array.length; ++i)
               array[i] = message.getIntegerArrayValue().get(i);
            return new ROS2Parameter(name, type, array);
         }
         case DOUBLE_ARRAY:
         {
            double[] array = new double[message.getDoubleArrayValue().size()];
            for (int i = 0; i < array.length; ++i)
               array[i] = message.getDoubleArrayValue().get(i);
            return new ROS2Parameter(name, type, array);
         }
         case STRING_ARRAY:
            return new ROS2Parameter(name, type, message.getStringArrayValue().toStringArray());
         default:
            throw new IllegalArgumentException("Unknown parameter type: " + type);
      }
   }

   void toMessage(ParameterValue message)
   {
      message.setType(type.getId());
      switch (type)
      {
         case NOT_SET:
            break;
         case BOOL:
            message.setBoolValue((Boolean) value);
            break;
         case INTEGER:
            message.setIntegerValue((Long) value);
            break;
         case DOUBLE:
            message.setDoubleValue((Double) value);
            break;
         case STRING:
            message.setStringValue((String) value);
            break;
         case BYTE_ARRAY:
            message.getByteArrayValue().clear();
            message.getByteArrayValue().addAll((byte[]) value);
            break;
         case BOOL_ARRAY:
            message.getBoolArrayValue().clear();
            message.getBoolArrayValue().addAll((boolean[]) value);
            break;
         case INTEGER_ARRAY:
            message.getIntegerArrayValue().clear();
            message.getIntegerArrayValue().addAll((long[]) value);
            break;
         case DOUBLE_ARRAY:
            message.getDoubleArrayValue().clear();
            message.getDoubleArrayValue().addAll((double[]) value);
            break;
         case STRING_ARRAY:
            message.getStringArrayValue().clear();
            message.getStringArrayValue().addAll((String[]) value);
            break;
      }
   }

   void toMessage(Parameter message)
   {
      message.setName(name);
      toMessage(message.getValue());
   }

   public String getName()
   {
      return name;
   }

   public ROS2ParameterType getType()
   {
      return type;
   }

   public Object getValue()
   {
      if (value instanceof byte[])
         return ((byte[]) value).clone();
      if (value instanceof boolean[])
         return ((boolean[]) value).clone();
      if (value instanceof long[])
         return ((long[]) value).clone();
      if (value instanceof double[])
         return ((double[]) value).clone();
      if (value instanceof String[])
         return ((String[]) value).clone();
      return value;
   }

   public boolean asBoolean()
   {
      return (Boolean) checkType(ROS2ParameterType.BOOL);
   }

   public long asLong()
   {
      return (Long) checkType(ROS2ParameterType.INTEGER);
   }

   public int asInt()
   {
      return Math.toIntExact(asLong());
   }

   public double asDouble()
   {
      return (Double) checkType(ROS2ParameterType.DOUBLE);
   }

   public String asString()
   {
      return (String) checkType(ROS2ParameterType.STRING);
   }

   public byte[] asByteArray()
   {
      return ((byte[]) checkType(ROS2ParameterType.BYTE_ARRAY)).clone();
   }

   public boolean[] asBooleanArray()
   {
      return ((boolean[]) checkType(ROS2ParameterType.BOOL_ARRAY)).clone();
   }

   public long[] asLongArray()
   {
      return ((long[]) checkType(ROS2ParameterType.INTEGER_ARRAY)).clone();
   }

   public double[] asDoubleArray()
   {
      return ((double[]) checkType(ROS2ParameterType.DOUBLE_ARRAY)).clone();
   }

   public String[] asStringArray()
   {
      return ((String[]) checkType(ROS2ParameterType.STRING_ARRAY)).clone();
   }

   private Object checkType(ROS2ParameterType expected)
   {
      if (type != expected)
      {
         throw new IllegalStateException("Parameter '" + name + "' is of type " + type.getRosName() + ", not " + expected.getRosName());
      }
      return value;
   }

   @Override
   public boolean equals(Object obj)
   {
      if (this == obj)
      {
         return true;
      }
      if (!(obj instanceof ROS2Parameter))
      {
         return false;
      }
      ROS2Parameter other = (ROS2Parameter) obj;
      return name.equals(other.name) && type == other.type && Objects.deepEquals(value, other.value);
   }

   @Override
   public int hashCode()
   {
      return Objects.hash(name, type, Arrays.deepHashCode(new Object[] {value}));
   }

   @Override
   public String toString()
   {
      String valueString;
      switch (type)
      {
         case BYTE_ARRAY:
            valueString = Arrays.toString((byte[]) value);
            break;
         case BOOL_ARRAY:
            valueString = Arrays.toString((boolean[]) value);
            break;
         case INTEGER_ARRAY:
            valueString = Arrays.toString((long[]) value);
            break;
         case DOUBLE_ARRAY:
            valueString = Arrays.toString((double[]) value);
            break;
         case STRING_ARRAY:
            valueString = Arrays.toString((String[]) value);
            break;
         default:
            valueString = String.valueOf(value);
            break;
      }
      return name + "=" + valueString + " (" + type.getRosName() + ")";
   }
}
