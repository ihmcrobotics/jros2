package us.ihmc.fastddsjava.cdr.idl;

import org.junit.jupiter.api.Test;
import us.ihmc.fastddsjava.cdr.CDRBuffer;

import static org.junit.jupiter.api.Assertions.*;

public class IDLStringSequenceTest
{
   private static final int INITIAL_CAPACITY = 8;

   @Test
   public void testInitialization()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      assertEquals(0, sequence.size());
      assertEquals(INITIAL_CAPACITY, sequence.capacity());
   }

   @Test
   public void testAddString()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         sequence.add("String" + i);
      }

      assertEquals(INITIAL_CAPACITY, sequence.size());
      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         assertEquals("String" + i, sequence.getAsString(i));
      }
   }

   @Test
   public void testAddStringBuilder()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         sequence.add(new StringBuilder("Builder" + i));
      }

      assertEquals(INITIAL_CAPACITY, sequence.size());
      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         assertEquals("Builder" + i, sequence.getAsString(i));
      }
   }

   @Test
   public void testAddWithAutoCreate()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         sequence.add().append("Auto").append(i);
      }

      assertEquals(INITIAL_CAPACITY, sequence.size());
      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         assertEquals("Auto" + i, sequence.getAsString(i));
      }
   }

   @Test
   public void testAddWithLength()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      StringBuilder sb = sequence.add(32);
      sb.append("TestString");

      assertEquals(1, sequence.size());
      assertEquals("TestString", sequence.getAsString(0));
      assertTrue(sequence.get(0).capacity() >= 32);
   }

   @Test
   public void testRemoveLast()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("First");
      sequence.add("Second");
      sequence.add("Third");

      sequence.removeLast();

      assertEquals(2, sequence.size());
      assertEquals("First", sequence.getAsString(0));
      assertEquals("Second", sequence.getAsString(1));
   }

   @Test
   public void testRemoveAtIndex()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("A");
      sequence.add("B");
      sequence.add("C");
      sequence.add("D");

      sequence.remove(1);

      assertEquals(3, sequence.size());
      assertEquals("A", sequence.getAsString(0));
      assertEquals("C", sequence.getAsString(1));
      assertEquals("D", sequence.getAsString(2));
   }

   @Test
   public void testRemoveAtBeginning()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("First");
      sequence.add("Second");
      sequence.add("Third");

      sequence.remove(0);

      assertEquals(2, sequence.size());
      assertEquals("Second", sequence.getAsString(0));
      assertEquals("Third", sequence.getAsString(1));
   }

   @Test
   public void testGet()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("TestA");
      sequence.add("TestB");

      assertEquals("TestA", sequence.get(0).toString());
      assertEquals("TestB", sequence.get(1).toString());
   }

   @Test
   public void testGetAsString()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("Hello");
      sequence.add("World");

      assertEquals("Hello", sequence.getAsString(0));
      assertEquals("World", sequence.getAsString(1));
   }

   @Test
   public void testIterator()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("One");
      sequence.add("Two");
      sequence.add("Three");

      int index = 0;
      String[] expected = {"One", "Two", "Three"};
      for (String str : sequence)
      {
         assertEquals(expected[index++], str);
      }
      assertEquals(3, index);
   }

   @Test
   public void testIteratorRemove()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("First");
      sequence.add("Second");
      sequence.add("Third");

      var iterator = sequence.iterator();
      iterator.next();
      iterator.next();
      iterator.remove();

      assertEquals(2, sequence.size());
      assertEquals("First", sequence.getAsString(0));
      assertEquals("Third", sequence.getAsString(1));
   }

   @Test
   public void testClear()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("A");
      sequence.add("B");

      int originalCapacity = sequence.capacity();
      sequence.clear();

      assertEquals(0, sequence.size());
      assertEquals(originalCapacity, sequence.capacity());
   }

   @Test
   public void testSet()
   {
      IDLStringSequence source = new IDLStringSequence(INITIAL_CAPACITY);
      source.add("X");
      source.add("Y");
      source.add("Z");

      IDLStringSequence target = new IDLStringSequence();
      target.set(source);

      assertEquals(source.size(), target.size());
      for (int i = 0; i < source.size(); ++i)
      {
         assertEquals(source.getAsString(i), target.getAsString(i));
      }

      // Verify source is unaffected
      assertEquals(3, source.size());
   }

   @Test
   public void testToStringArray()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      sequence.add("Alpha");
      sequence.add("Beta");
      sequence.add("Gamma");

      String[] array = sequence.toStringArray();

      assertEquals(3, array.length);
      assertEquals("Alpha", array[0]);
      assertEquals("Beta", array[1]);
      assertEquals("Gamma", array[2]);
   }

   @Test
   public void testEmptySequence()
   {
      IDLStringSequence sequence = new IDLStringSequence();

      assertEquals(0, sequence.capacity());
      assertEquals(0, sequence.size());
      assertDoesNotThrow(sequence::clear);
   }

   @Test
   public void testAddBeyondCapacity()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);

      for (int i = 0; i < INITIAL_CAPACITY; ++i)
      {
         sequence.add("Item" + i);
      }

      sequence.add("Extra");

      assertEquals(INITIAL_CAPACITY + 1, sequence.size());
      assertTrue(sequence.capacity() > INITIAL_CAPACITY);
      assertEquals("Extra", sequence.getAsString(INITIAL_CAPACITY));
   }

   @Test
   public void testDeserializeWithPreallocatedCapacity()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      CDRBuffer buffer = new CDRBuffer();
      buffer.ensureRemainingCapacity(256);
      buffer.writePayloadHeader();
      buffer.writeInt(2);
      buffer.writeString(new StringBuilder("alpha"));
      buffer.writeString(new StringBuilder("beta"));

      buffer.rewind();
      buffer.readPayloadHeader();
      sequence.deserialize(buffer);

      assertEquals(2, sequence.size());
      assertEquals("alpha", sequence.getAsString(0));
      assertEquals("beta", sequence.getAsString(1));
   }

   @Test
   public void testCalculateSizeBytesMatchesSerialize()
   {
      IDLStringSequence sequence = new IDLStringSequence();
      sequence.add("SpineYaw");
      sequence.add("LeftShoulderPitch");
      sequence.add("RightElbow");

      int calculatedBytes = sequence.calculateSizeBytes(0);

      CDRBuffer buffer = new CDRBuffer();
      buffer.ensureRemainingCapacity(512);
      buffer.writePayloadHeader();
      int bodyStartPosition = buffer.getBufferUnsafe().position();
      sequence.serialize(buffer);
      int serializedBytes = buffer.getBufferUnsafe().position() - bodyStartPosition;

      assertEquals(serializedBytes, calculatedBytes);
   }

   @Test
   public void testDeserializeGrowingReusedSequence()
   {
      IDLStringSequence sequence = new IDLStringSequence(INITIAL_CAPACITY);
      CDRBuffer buffer = new CDRBuffer();
      buffer.ensureRemainingCapacity(256);
      buffer.writePayloadHeader();
      buffer.writeInt(1);
      buffer.writeString(new StringBuilder("first"));

      buffer.rewind();
      buffer.readPayloadHeader();
      sequence.deserialize(buffer);

      buffer.rewind();
      buffer.writePayloadHeader();
      buffer.writeInt(3);
      buffer.writeString(new StringBuilder("one"));
      buffer.writeString(new StringBuilder("two"));
      buffer.writeString(new StringBuilder("three"));

      buffer.rewind();
      buffer.readPayloadHeader();
      sequence.deserialize(buffer);

      assertEquals(3, sequence.size());
      assertEquals("one", sequence.getAsString(0));
      assertEquals("two", sequence.getAsString(1));
      assertEquals("three", sequence.getAsString(2));
   }

   @Test
   public void testSetToItselfKeepsContent()
   {
      IDLStringSequence sequence = new IDLStringSequence();
      sequence.add("alpha");
      sequence.add("bëta");

      sequence.set(sequence);

      assertEquals(2, sequence.size());
      assertEquals("alpha", sequence.getAsString(0));
      assertEquals("bëta", sequence.getAsString(1));

      IDLWStringSequence wide = new IDLWStringSequence();
      wide.add("😀");
      wide.set(wide);
      assertEquals(1, wide.size());
      assertEquals("😀", wide.getAsString(0));
   }

   @Test
   public void testSetWithSharedElementKeepsContentAndSeparates()
   {
      StringBuilder shared = new StringBuilder("shared");
      IDLStringSequence source = new IDLStringSequence();
      source.add(shared);
      IDLStringSequence target = new IDLStringSequence();
      target.add(shared);

      target.set(source);

      assertEquals("shared", source.getAsString(0), "the source must not be erased");
      assertEquals("shared", target.getAsString(0));
      assertNotSame(source.get(0), target.get(0));
      shared.append("!");
      assertEquals("shared", target.getAsString(0), "the target no longer shares the element");

      // Ordinary elements are reused
      StringBuilder reused = target.get(0);
      source.get(0).setLength(0);
      source.get(0).append("next");
      target.set(source);
      assertSame(reused, target.get(0));
      assertEquals("next", target.getAsString(0));
   }

   @Test
   public void testNullElementsAndBoundsAreRejected()
   {
      IDLStringSequence sequence = new IDLStringSequence();
      assertThrows(NullPointerException.class, () -> sequence.add((StringBuilder) null));
      assertThrows(NullPointerException.class, () -> sequence.addAll(new String[] {"ok", null}));
      assertThrows(NullPointerException.class, () -> sequence.addAll(new StringBuilder[] {new StringBuilder("ok"), null}));
      assertThrows(NullPointerException.class, () -> sequence.addAll(java.util.Arrays.asList("ok", null)));
      assertEquals(0, sequence.size(), "failed null-containing addAll must not partially mutate sequence");

      assertThrows(IndexOutOfBoundsException.class, sequence::removeLast);
      assertThrows(IndexOutOfBoundsException.class, () -> sequence.remove(-1));
      assertThrows(IndexOutOfBoundsException.class, () -> sequence.remove(0));
      assertThrows(IllegalArgumentException.class, () -> new IDLStringSequence(-1));
   }
}
