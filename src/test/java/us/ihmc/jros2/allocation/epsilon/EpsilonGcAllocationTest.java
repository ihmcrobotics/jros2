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
package us.ihmc.jros2.allocation.epsilon;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GC-free control loop smoke test: runs {@link EpsilonControlLoopChild} (1 kHz {@code JointState} controller,
 * {@link us.ihmc.jros2.ROS2CallbackExecutor} estimator, 30 Hz 1 MB {@code Image} {@link us.ihmc.jros2.AsyncROS2Node}
 * camera, polling, and statistics) in a child JVM with Epsilon GC (no garbage collector: memory is never freed).
 * Verifies the process completes cleanly without OOM and with bounded steady-state heap growth after warm-up.
 */
@Tag("allocation")
public class EpsilonGcAllocationTest
{
   static final int HEAP_MB = 256;
   static final int WARMUP_SECONDS = 5;
   static final int MEASURED_SECONDS = 5;
   /** Upper bound on heap growth after warm-up across ~150 MB of traffic (tolerates one-time JIT/TLAB noise). */
   static final long MAX_STEADY_STATE_GROWTH_BYTES = 2L * 1024 * 1024;
   private static final long CHILD_TIMEOUT_MINUTES = 2;

   @Test
   public void testControlLoopRunsWithoutCollector() throws Exception
   {
      boolean intraprocess = Boolean.parseBoolean(System.getProperty("fastdds.intraprocess.delivery", "false"));
      List<String> command = new ArrayList<>();
      command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
      for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments())
      {
         if (argument.equals("-XX:-DoEscapeAnalysis") || argument.startsWith("-Djros2.") || argument.startsWith("-Dfastdds."))
            command.add(argument);
      }
      command.add("-XX:+UnlockExperimentalVMOptions");
      command.add("-XX:+UseEpsilonGC");
      command.add("-Xms" + HEAP_MB + "m");
      command.add("-Xmx" + HEAP_MB + "m");
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(EpsilonControlLoopChild.class.getName());
      command.add(Integer.toString(WARMUP_SECONDS));
      command.add(Integer.toString(MEASURED_SECONDS));

      ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
      builder.environment().put("FASTDDS_INTRAPROCESS_DELIVERY", Boolean.toString(intraprocess));
      Path log = Files.createTempFile("jros2-epsilon-child", ".log");
      List<String> lines;
      boolean finished;
      int exit = -1;
      try
      {
         builder.redirectOutput(log.toFile());
         Process process = builder.start();
         finished = process.waitFor(CHILD_TIMEOUT_MINUTES, TimeUnit.MINUTES);
         if (!finished)
         {
            process.destroyForcibly();
            process.waitFor(30, TimeUnit.SECONDS);
         }
         else
         {
            exit = process.exitValue();
         }
         lines = Files.readAllLines(log, StandardCharsets.UTF_8);
      }
      finally
      {
         Files.deleteIfExists(log);
      }

      StringBuilder output = new StringBuilder();
      String result = null;
      for (String line : lines)
      {
         if (line.startsWith(EpsilonControlLoopChild.PREFIX) || line.contains("OutOfMemoryError") || line.contains("Exception"))
            output.append(line).append('\n');
         if (line.startsWith(EpsilonControlLoopChild.PREFIX + "RESULT "))
            result = line;
      }
      String label = "Epsilon GC, " + HEAP_MB + " MB heap, intraprocess " + (intraprocess ? "USER_DATA_ONLY" : "OFF");
      System.out.println(label + "\n" + output);
      assertTrue(finished, label + ": the child did not finish\n" + output);
      assertTrue(lines.stream().noneMatch(line -> line.contains("OutOfMemoryError")), label + ": out of memory\n" + output);
      assertEquals(0, exit, label + ": exit code\n" + String.join("\n", lines));
      assertNotNull(result, label + ": no result\n" + output);
      long growth = value(result, "growth");
      long maxGrowth = value(result, "maxGrowth");
      assertTrue(growth <= MAX_STEADY_STATE_GROWTH_BYTES,
                 label + ": used heap grew by " + growth + " bytes after warm-up (limit " + MAX_STEADY_STATE_GROWTH_BYTES + ")\n" + output);
      assertTrue(maxGrowth <= MAX_STEADY_STATE_GROWTH_BYTES,
                 label + ": peak heap growth was " + maxGrowth + " bytes during measurement (limit " + MAX_STEADY_STATE_GROWTH_BYTES + ")\n" + output);
      assertEquals(0, value(result, "receiveFailures"), label + "\n" + output);
      long published = value(result, "jointsPublished");
      assertEquals(1000L * (WARMUP_SECONDS + MEASURED_SECONDS), published);
      assertTrue(100 * value(result, "monitorJoints") >= 99 * published && 100 * value(result, "estimator") >= 99 * published, label + "\n" + output);
      assertTrue(10 * value(result, "monitorImages") >= 9 * value(result, "imagesPublished"), label + "\n" + output);
   }

   private static long value(String line, String key)
   {
      Matcher matcher = Pattern.compile(" " + key + "=(-?\\d+)").matcher(line);
      assertTrue(matcher.find(), key + " missing in " + line);
      return Long.parseLong(matcher.group(1));
   }
}
