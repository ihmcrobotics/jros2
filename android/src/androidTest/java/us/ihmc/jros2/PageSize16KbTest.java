/*
 *  Copyright 2026 Florida Institute for Human and Machine Cognition (IHMC)
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package us.ihmc.jros2;

import android.os.Build;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import us.ihmc.fastddsjava.natives.fastddsjava;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * On-device verification of 16 KB page size support (Android 15+).
 * Static ELF PT_LOAD alignment is verified by {@code scripts/docker/verify-natives.sh}.
 * On a 16 KB page device, a 4 KB aligned native library fails to load at runtime.
 */
@RunWith(AndroidJUnit4.class)
public class PageSize16KbTest
{
   private static final long SIZE_16K = 16384;
   private static final String[] BUNDLED_LIBRARIES = {"c++_shared", "fastcdr", "fastdds", "jnifastddsjava"};

   @Test
   public void devicePageSizeMatchesExpectation()
   {
      long pageSize = Os.sysconf(OsConstants._SC_PAGESIZE);
      Log.i(AndroidTestSupport.TAG, "page size " + pageSize + ", ABIs " + String.join(",", Build.SUPPORTED_ABIS) + ", API " + Build.VERSION.SDK_INT);

      String expected = AndroidTestSupport.argument("expectedPageSize");
      if (expected != null)
      {
         assertEquals("device page size", Long.parseLong(expected), pageSize);
      }
      assertTrue(pageSize == 4096 || pageSize == SIZE_16K || pageSize == 65536);
   }

   @Test
   public void allBundledLibrariesLoadAtDevicePageSize()
   {
      long pageSize = Os.sysconf(OsConstants._SC_PAGESIZE);
      List<String> failures = new ArrayList<>();
      System.loadLibrary("log");
      for (String library : BUNDLED_LIBRARIES)
      {
         try
         {
            System.loadLibrary(library);
         }
         catch (UnsatisfiedLinkError e)
         {
            failures.add("lib" + library + ".so: " + e.getMessage());
         }
      }
      assertTrue("Libraries failed to load with page size " + pageSize + ":\n" + String.join("\n", failures), failures.isEmpty());
      assertTrue("Native ABI call failed after loading libraries", fastddsjava.abiVersion() > 0);
   }
}
