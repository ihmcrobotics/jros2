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
package us.ihmc.fastddsjava.cdr.idl;

import us.ihmc.fastddsjava.cdr.CDRBuffer;

import java.nio.DoubleBuffer;
import java.util.Iterator;

/**
 * IDL sequence of float64 values backed by a heap {@link DoubleBuffer}.
 * <p>
 * The sequence is (de)serialized in bulk: aligned once, then copied in one operation honoring the CDR byte order.
 * </p>
 */
public class IDLDoubleSequence extends IDLSequence<IDLDoubleSequence> implements Iterable<Double>
{
   private static final DoubleBuffer EMPTY_BUFFER = DoubleBuffer.allocate(0);
   private static final int ELEMENT_SIZE_BYTES = 8;

   private DoubleBuffer buffer;

   public IDLDoubleSequence()
   {
      buffer = EMPTY_BUFFER;
   }

   public IDLDoubleSequence(int capacity)
   {
      this(capacity, IDLSequence.UNBOUNDED_MAX_SIZE);
   }

   public IDLDoubleSequence(int capacity, int maxSize)
   {
      super(capacity, maxSize);

      buffer = EMPTY_BUFFER;

      ensureMinCapacity(capacity);
   }

   /**
    * Get the backing heap {@link DoubleBuffer} holding all double values in the sequence.
    * Use this for efficient copy operations, however, ensure the buffer is the correct capacity
    * first with {@link #ensureMinCapacity(int)}! The buffer's position is the size of the sequence.
    *
    * @return the buffer of double values
    */
   public DoubleBuffer getBuffer()
   {
      return buffer;
   }

   @Override
   public int size()
   {
      return buffer.position();
   }

   @Override
   public int capacity()
   {
      return buffer.capacity();
   }

   @Override
   public void clear()
   {
      buffer.clear();
   }

   /**
    * Sets the element at {@code index} without requiring sequential {@link #add(double)} calls.
    * Extends the logical {@link #size()} when {@code index} is at or beyond the current size.
    *
    * @throws IllegalArgumentException if {@code index} is not below the upper bound of the sequence
    */
   public void putAt(int index, double value)
   {
      if (index < 0)
      {
         throw new IndexOutOfBoundsException("Index: " + index);
      }
      ensureSizeWithinBound(index + 1);
      buffer.put(index, value);
      if (buffer.position() <= index)
         buffer.position(index + 1);
   }

   /**
    * Appends a double value to the end of the sequence.
    *
    * @param value the double value to add
    * @throws IllegalArgumentException if the sequence is bounded and already full
    */
   public void add(double value)
   {
      ensureSizeWithinBound(buffer.position() + 1);
      buffer.put(value);
   }

   /**
    * Appends all double values from the array to the end of the sequence.
    * This is a highly efficient bulk operation using NIO buffer operations.
    *
    * @param values the double array to add
    * @throws IllegalArgumentException if the result would exceed the upper bound (nothing is added)
    */
   public void addAll(double[] values)
   {
      long newSize = (long) buffer.position() + values.length;
      if (newSize > getMaxSize())
      {
         throw exceedsUpperBound(newSize);
      }
      ensureSizeWithinBound((int) newSize);
      buffer.put(values);
   }

   /**
    * Removes and returns the last element from the sequence.
    *
    * @return the last element in the sequence
    */
   public double remove()
   {
      double value = buffer.get(buffer.position() - 1);
      buffer.position(buffer.position() - 1);
      return value;
   }

   /**
    * Removes and returns the element at the specified index.
    * Shifts subsequent elements left by one position.
    *
    * @param index the index of the element to remove
    * @return the element at the specified index
    */
   public double remove(int index)
   {
      int size = buffer.position();
      if (index < 0 || index >= size)
      {
         throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
      }
      double[] array = buffer.array();
      int offset = buffer.arrayOffset();
      double value = array[offset + index];
      System.arraycopy(array, offset + index + 1, array, offset + index, size - index - 1);
      buffer.position(size - 1);
      return value;
   }

   /**
    * Returns the element at the specified index.
    *
    * @param index the index of the element to return
    * @return the element at the specified index
    */
   public double get(int index)
   {
      return buffer.get(index);
   }

   /**
    * {@inheritDoc}
    */
   @Override
   public boolean ensureMinCapacity(int desiredCapacity)
   {
      if (buffer.capacity() >= desiredCapacity)
      {
         return true;
      }

      int newCapacity = grownCapacity(buffer.capacity(), desiredCapacity);
      if (newCapacity < 0)
      {
         return false;
      }

      int size = buffer.position();
      DoubleBuffer newBuffer = DoubleBuffer.allocate(newCapacity);
      System.arraycopy(buffer.array(), buffer.arrayOffset(), newBuffer.array(), newBuffer.arrayOffset(), size);
      newBuffer.position(size);

      buffer = newBuffer;

      return true;
   }

   @Override
   public int elementSizeBytes(int currentAlignment, int i)
   {
      return ELEMENT_SIZE_BYTES; // Size of double element (alignment added by caller)
   }

   @Override
   protected int minimumElementSizeBytes()
   {
      return ELEMENT_SIZE_BYTES;
   }

   @Override
   public int calculateSizeBytes(int currentAlignment)
   {
      return primitiveSequenceSizeBytes(currentAlignment, size(), ELEMENT_SIZE_BYTES);
   }

   @Override
   public void readElement(CDRBuffer cdrBuffer)
   {
      add(cdrBuffer.readDouble());
   }

   @Override
   public void writeElement(int i, CDRBuffer cdrBuffer)
   {
      cdrBuffer.writeDouble(buffer.get(i));
   }

   /**
    * Writes the length and all elements in bulk.
    *
    * @throws IllegalArgumentException if the sequence has more elements than its upper bound
    */
   @Override
   public void serialize(CDRBuffer cdrBuffer)
   {
      checkSizeWithinBound();

      int size = buffer.position();
      cdrBuffer.writeSequenceLength(size);
      cdrBuffer.writeDoubleArray(buffer.array(), buffer.arrayOffset(), size);
   }

   /**
    * Reads the length and all elements in bulk, replacing the content of this sequence.
    *
    * @throws us.ihmc.fastddsjava.cdr.CDRDeserializationException if the length exceeds the upper bound or the remaining payload
    */
   @Override
   public void deserialize(CDRBuffer cdrBuffer)
   {
      buffer.clear();

      int size = cdrBuffer.readSequenceLength(ELEMENT_SIZE_BYTES, getMaxSize());
      ensureMinCapacity(size);
      cdrBuffer.readDoubleArray(buffer.array(), buffer.arrayOffset(), size);
      buffer.position(size);
   }

   /**
    * {@inheritDoc}
    */
   @Override
   public void set(IDLDoubleSequence other)
   {
      int othersElements = other.size();
      if (othersElements > getMaxSize())
      {
         throw exceedsUpperBound(othersElements);
      }

      buffer.clear();
      ensureMinCapacity(othersElements);

      System.arraycopy(other.buffer.array(), other.buffer.arrayOffset(), buffer.array(), buffer.arrayOffset(), othersElements);
      buffer.position(othersElements);
   }

   @Override
   public String toString()
   {
      StringBuilder builder = new StringBuilder();
      builder.append('[');
      for (int i = 0; i < size(); ++i)
      {
         builder.append(buffer.get(i));
         if (i < size() - 1)
         {
            builder.append(',').append(' ');
         }
      }
      builder.append(']');
      return builder.toString();
   }

   /**
    * Iterates over the elements as {@link Double} objects. Allocates an iterator and boxes the elements; use
    * {@link #get(int)} and {@link #size()} for allocation-free access.
    */
   @Override
   public Iterator<Double> iterator()
   {
      return new Iterator<>()
      {
         private int index = 0;

         @Override
         public boolean hasNext()
         {
            return index < size();
         }

         @Override
         public Double next()
         {
            return buffer.get(index++);
         }

         @Override
         public void remove()
         {
            IDLDoubleSequence.this.remove(--index);
         }
      };
   }
}
