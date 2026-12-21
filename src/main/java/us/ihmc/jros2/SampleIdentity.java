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

import java.util.Objects;

/**
 * RTPS sample identity: the 16-byte GUID of a DDS entity and a 64-bit sequence number, used to correlate ROS 2
 * service requests and responses. Mutable so callers can reuse one instance without allocating.
 */
public final class SampleIdentity
{
   /** Sentinel representing RTPS {@code SequenceNumber_t::unknown()}. */
   public static final long UNKNOWN_SEQUENCE_NUMBER = -1L;

   private final Guid writerGuid = new Guid();
   private long sequenceNumber = UNKNOWN_SEQUENCE_NUMBER;

   public SampleIdentity()
   {
   }

   public SampleIdentity(Guid writerGuid, long sequenceNumber)
   {
      if (writerGuid != null)
      {
         this.writerGuid.set(writerGuid);
      }
      this.sequenceNumber = sequenceNumber;
   }

   public Guid getWriterGuid()
   {
      return writerGuid;
   }

   public long getSequenceNumber()
   {
      return sequenceNumber;
   }

   public void setSequenceNumber(long sequenceNumber)
   {
      this.sequenceNumber = sequenceNumber;
   }

   public void set(SampleIdentity other)
   {
      if (other != this)
      {
         writerGuid.set(other.writerGuid);
         sequenceNumber = other.sequenceNumber;
      }
   }

   public void reset()
   {
      java.util.Arrays.fill(writerGuid.getValue(), (byte) 0);
      sequenceNumber = UNKNOWN_SEQUENCE_NUMBER;
   }

   @Override
   public boolean equals(Object obj)
   {
      if (this == obj)
      {
         return true;
      }
      if (!(obj instanceof SampleIdentity))
      {
         return false;
      }
      SampleIdentity other = (SampleIdentity) obj;
      return sequenceNumber == other.sequenceNumber && writerGuid.equals(other.writerGuid);
   }

   @Override
   public int hashCode()
   {
      return Objects.hash(writerGuid, sequenceNumber);
   }

   @Override
   public String toString()
   {
      return "SampleIdentity{guid=" + writerGuid + ", seq=" + sequenceNumber + "}";
   }
}
