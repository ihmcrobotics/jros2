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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import us.ihmc.fastddsjava.natives.fastddsjava;
import us.ihmc.fastddsjava.profiles.ProfilesXML;
import us.ihmc.fastddsjava.profiles.gen.PropertyPolicyType;
import us.ihmc.fastddsjava.profiles.gen.PropertyType;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * SROS2: rcl settings semantics, keystore lookup, the exact rmw_fastrtps DDS-Security properties, fail-closed Enforce and
 * Permissive fallback, encrypted jros2-to-jros2 communication, and (with a ROS 2 CLI) secure interop with a ROS 2 listener.
 * <p>
 * Generates a fresh SROS2 keystore in a temporary directory using the {@code openssl} CLI (governance and permissions valid
 * for domains 0-232, enclaves {@code /talker_listener/talker} and {@code /talker_listener/listener}). Falls back to
 * placeholder files for non-crypto configuration unit tests if {@code openssl} is unavailable.
 */
public class SROS2Test
{
   static final String TALKER = "/talker_listener/talker";
   static final String LISTENER = "/talker_listener/listener";
   private static final DateTimeFormatter XML_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC);

   @TempDir
   static Path keystoreRoot;
   private static String keystorePath;
   private static boolean realCryptoKeystore;

   static
   {
      jros2.load();
   }

   @BeforeAll
   public static void createKeystore() throws Exception
   {
      keystorePath = keystoreRoot.toString();
      if (tryCreateOpenSslKeystore(keystoreRoot, TALKER, LISTENER))
      {
         realCryptoKeystore = true;
      }
      else
      {
         realCryptoKeystore = false;
         for (String enclave : new String[] {TALKER, LISTENER})
         {
            Path dir = Files.createDirectories(keystoreRoot.resolve("enclaves" + enclave));
            for (String file : new String[] {"identity_ca.cert.pem", "cert.pem", "key.pem", "permissions_ca.cert.pem", "governance.p7s", "permissions.p7s"})
            {
               Files.writeString(dir.resolve(file), "placeholder");
            }
         }
      }
   }

   static boolean tryCreateOpenSslKeystore(Path keystore, String... enclaves) throws Exception
   {
      if (!runOpenSsl("version"))
      {
         return false;
      }
      Path privateDir = Files.createDirectories(keystore.resolve("private"));
      Path publicDir = Files.createDirectories(keystore.resolve("public"));
      Path enclavesDir = Files.createDirectories(keystore.resolve("enclaves"));
      Path workDir = Files.createDirectories(keystore.resolve("_work"));

      Path caKey = privateDir.resolve("ca.key.pem");
      Path caCert = publicDir.resolve("ca.cert.pem");
      Path caConfig = workDir.resolve("ca.cnf");
      // Explicit v3 CA config so OpenSSL 1.1.1 (Ubuntu 20.04) and OpenSSL 3.x both emit a self-verifiable CA certificate.
      Files.writeString(caConfig, """
            [req]
            distinguished_name = dn
            x509_extensions = v3_ca
            prompt = no

            [dn]
            CN = sros2testCA

            [v3_ca]
            basicConstraints = critical, CA:TRUE, pathlen:1
            keyUsage = critical, digitalSignature, keyCertSign, cRLSign
            subjectKeyIdentifier = hash
            authorityKeyIdentifier = keyid:always, issuer
            """);
      if (!runOpenSsl("genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", caKey.toString()))
         return false;
      if (!runOpenSsl("req", "-x509", "-new", "-key", caKey.toString(), "-sha256", "-days", "3650",
                      "-config", caConfig.toString(), "-out", caCert.toString()))
         return false;
      Files.copy(caCert, publicDir.resolve("identity_ca.cert.pem"));
      Files.copy(caCert, publicDir.resolve("permissions_ca.cert.pem"));

      Path governanceXml = enclavesDir.resolve("governance.xml");
      Path governanceP7s = enclavesDir.resolve("governance.p7s");
      Files.writeString(governanceXml, """
            <dds xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="http://www.omg.org/spec/DDS-SECURITY/20170901/omg_shared_ca_governance.xsd">
                <domain_access_rules>
                    <domain_rule>
                        <domains>
                          <id_range><min>0</min><max>232</max></id_range>
                        </domains>
                        <allow_unauthenticated_participants>false</allow_unauthenticated_participants>
                        <enable_join_access_control>true</enable_join_access_control>
                        <discovery_protection_kind>ENCRYPT</discovery_protection_kind>
                        <liveliness_protection_kind>ENCRYPT</liveliness_protection_kind>
                        <rtps_protection_kind>SIGN</rtps_protection_kind>
                        <topic_access_rules>
                            <topic_rule>
                                <topic_expression>*</topic_expression>
                                <enable_discovery_protection>true</enable_discovery_protection>
                                <enable_liveliness_protection>true</enable_liveliness_protection>
                                <enable_read_access_control>true</enable_read_access_control>
                                <enable_write_access_control>true</enable_write_access_control>
                                <metadata_protection_kind>ENCRYPT</metadata_protection_kind>
                                <data_protection_kind>ENCRYPT</data_protection_kind>
                            </topic_rule>
                        </topic_access_rules>
                    </domain_rule>
                </domain_access_rules>
            </dds>
            """);
      if (!runOpenSsl("smime", "-sign", "-text", "-md", "sha256", "-in", governanceXml.toString(), "-out", governanceP7s.toString(),
                      "-signer", caCert.toString(), "-inkey", caKey.toString()))
         return false;

      Instant now = Instant.now();
      String notBefore = XML_TIME.format(now.minus(1, ChronoUnit.DAYS));
      String notAfter = XML_TIME.format(now.plus(3650, ChronoUnit.DAYS));
      Path extFile = workDir.resolve("extensions.cnf");
      Files.writeString(extFile, "basicConstraints=CA:FALSE\n");

      int serial = 2;
      for (String enclave : enclaves)
      {
         Path dir = Files.createDirectories(keystore.resolve("enclaves" + enclave));
         Path key = dir.resolve("key.pem");
         Path cert = dir.resolve("cert.pem");
         Path csr = workDir.resolve("req-" + serial + ".csr");
         if (!runOpenSsl("genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", key.toString()))
            return false;
         if (!runOpenSsl("req", "-new", "-key", key.toString(), "-subj", "/CN=" + enclave.replace("/", "\\/"), "-out", csr.toString()))
            return false;
         if (!runOpenSsl("x509", "-req", "-in", csr.toString(), "-CA", caCert.toString(), "-CAkey", caKey.toString(),
                         "-set_serial", Integer.toString(serial++), "-days", "3650", "-sha256", "-extfile", extFile.toString(), "-out", cert.toString()))
            return false;

         String topicList = """
                           <topic>rq/*/_action/cancel_goalRequest</topic>
                           <topic>rq/*/_action/get_resultRequest</topic>
                           <topic>rq/*/_action/send_goalRequest</topic>
                           <topic>rq/*Request</topic>
                           <topic>rr/*/_action/cancel_goalReply</topic>
                           <topic>rr/*/_action/get_resultReply</topic>
                           <topic>rr/*/_action/send_goalReply</topic>
                           <topic>rt/*/_action/feedback</topic>
                           <topic>rt/*/_action/status</topic>
                           <topic>rr/*Reply</topic>
                           <topic>rt/*</topic>
               """;
         Path permXml = dir.resolve("permissions.xml");
         Path permP7s = dir.resolve("permissions.p7s");
         Files.writeString(permXml,
                           "<dds xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"http://www.omg.org/spec/DDS-SECURITY/20170901/omg_shared_ca_permissions.xsd\">\n"
                           + "  <permissions>\n"
                           + "    <grant name=\"" + enclave + "\">\n"
                           + "      <subject_name>CN=" + enclave + "</subject_name>\n"
                           + "      <validity>\n"
                           + "        <not_before>" + notBefore + "</not_before>\n"
                           + "        <not_after>" + notAfter + "</not_after>\n"
                           + "      </validity>\n"
                           + "      <allow_rule>\n"
                           + "        <domains><id_range><min>0</min><max>232</max></id_range></domains>\n"
                           + "        <publish><topics>\n" + topicList + "        </topics></publish>\n"
                           + "        <subscribe><topics>\n" + topicList + "        </topics></subscribe>\n"
                           + "      </allow_rule>\n"
                           + "      <allow_rule>\n"
                           + "        <domains><id_range><min>0</min><max>232</max></id_range></domains>\n"
                           + "        <publish><topics><topic>ros_discovery_info</topic></topics></publish>\n"
                           + "        <subscribe><topics><topic>ros_discovery_info</topic></topics></subscribe>\n"
                           + "      </allow_rule>\n"
                           + "      <default>DENY</default>\n"
                           + "    </grant>\n"
                           + "  </permissions>\n"
                           + "</dds>\n");
         if (!runOpenSsl("smime", "-sign", "-text", "-md", "sha256", "-in", permXml.toString(), "-out", permP7s.toString(),
                         "-signer", caCert.toString(), "-inkey", caKey.toString()))
            return false;
         Files.copy(governanceP7s, dir.resolve("governance.p7s"));
         Files.copy(caCert, dir.resolve("identity_ca.cert.pem"));
         Files.copy(caCert, dir.resolve("permissions_ca.cert.pem"));
      }
      return true;
   }

   private static boolean runOpenSsl(String... args)
   {
      List<String> command = new ArrayList<>(args.length + 1);
      command.add("openssl");
      for (String arg : args)
      {
         command.add(arg);
      }
      try
      {
         Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
         process.getInputStream().readAllBytes();
         return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0;
      }
      catch (IOException | InterruptedException e)
      {
         return false;
      }
   }

   @AfterEach
   public void clearSystemProperties()
   {
      for (jros2Settings.Key key : jros2Settings.Key.values())
      {
         System.clearProperty(key.property);
      }
   }

   static Function<jros2Settings.Key, String> settings(Object... keyValues)
   {
      return ROS2DiscoveryConfigurationTest.settings(keyValues);
   }

   static Function<jros2Settings.Key, String> enforce(String keystore)
   {
      return settings(jros2Settings.Key.SECURITY_ENABLE, "true", jros2Settings.Key.SECURITY_STRATEGY, "Enforce", jros2Settings.Key.SECURITY_KEYSTORE, keystore);
   }

   @Test
   public void testDisabledUnlessExactlyTrue()
   {
      for (String value : new String[] {null, "", "True", "TRUE", "1", "yes", " true"})
      {
         ROS2SecurityConfiguration configuration = ROS2SecurityConfiguration.resolve("/",
                                                                                     settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                                              value,
                                                                                              jros2Settings.Key.SECURITY_STRATEGY,
                                                                                              "Enforce"),
                                                                                     () -> true);
         assertEquals(ROS2SecurityConfiguration.Status.DISABLED, configuration.getStatus(), String.valueOf(value));
         assertTrue(configuration.getProperties().isEmpty());
      }
   }

   @Test
   public void testExactRmwFastrtpsProperties()
   {
      ROS2SecurityConfiguration configuration = ROS2SecurityConfiguration.resolve(TALKER, enforce(keystorePath), () -> true);
      assertEquals(ROS2SecurityConfiguration.Status.ENABLED, configuration.getStatus());
      assertTrue(configuration.isEnforce());
      File expectedDir = new File(keystorePath, "enclaves/talker_listener/talker");
      assertEquals(expectedDir, configuration.getSecurityDirectory());
      String directoryUri = expectedDir.getPath().replace('\\', '/');

      Map<String, String> expected = new LinkedHashMap<>();
      expected.put("dds.sec.auth.plugin", "builtin.PKI-DH");
      expected.put("dds.sec.auth.builtin.PKI-DH.identity_ca", "file://" + directoryUri + "/identity_ca.cert.pem");
      expected.put("dds.sec.auth.builtin.PKI-DH.identity_certificate", "file://" + directoryUri + "/cert.pem");
      expected.put("dds.sec.auth.builtin.PKI-DH.private_key", "file://" + directoryUri + "/key.pem");
      expected.put("dds.sec.crypto.plugin", "builtin.AES-GCM-GMAC");
      expected.put("dds.sec.access.plugin", "builtin.Access-Permissions");
      expected.put("dds.sec.access.builtin.Access-Permissions.permissions_ca", "file://" + directoryUri + "/permissions_ca.cert.pem");
      expected.put("dds.sec.access.builtin.Access-Permissions.governance", "file://" + directoryUri + "/governance.p7s");
      expected.put("dds.sec.access.builtin.Access-Permissions.permissions", "file://" + directoryUri + "/permissions.p7s");
      assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(configuration.getProperties().entrySet()));
   }

   @Test
   public void testParticipantXmlCarriesTheProperties()
   {
      ParticipantProfiles.Environment environment = new ParticipantProfiles.Environment(enforce(keystorePath), new String[0], () -> true, false, host ->
      {
         throw new java.net.UnknownHostException(host);
      });
      ParticipantProfiles.ParticipantConfiguration configuration = ParticipantProfiles.build("p_sec",
                                                                                             "talker",
                                                                                             0,
                                                                                             ROS2NodeOptions.defaults()
                                                                                                            .enclave(TALKER)
                                                                                                            .threadSettings(new ROS2ThreadSettings().priority(0)),
                                                                                             environment);
      PropertyPolicyType policy = configuration.profile.getRtps().getPropertiesPolicy();
      assertNotNull(policy);
      List<PropertyType> properties = ((PropertyPolicyType.Properties) policy.getPropertiesOrBinaryProperties().get(0)).getProperty();
      assertEquals(10, properties.size());
      assertEquals("dds.sec.auth.plugin", properties.get(0).getName());
      assertEquals("fastdds.type_propagation", properties.get(9).getName());
      assertEquals("disabled", properties.get(9).getValue());

      ProfilesXML profilesXML = new ProfilesXML();
      profilesXML.addParticipantProfile(configuration.profile);
      String xml = profilesXML.marshall();
      File expectedDir = new File(keystorePath, "enclaves/talker_listener/talker");
      String directoryUri = expectedDir.getPath().replace('\\', '/');
      assertTrue(xml.contains("<propertiesPolicy><properties><property><name>dds.sec.auth.plugin</name><value>builtin.PKI-DH</value></property>"), xml);
      assertTrue(xml.contains("<property><name>dds.sec.auth.builtin.PKI-DH.private_key</name><value>file://" + directoryUri + "/key.pem</value></property>"), xml);
      // Security log thread settings only when security is active
      assertTrue(xml.contains("<security_log_thread><priority>0</priority></security_log_thread>"), xml);
      // The enclave user data uses the node's enclave
      assertEquals(TALKER, configuration.enclave);
      assertTrue(ROS2NodePrintout.format(ROS2Node.class, configuration).toString().contains("SROS2 security: enabled (Enforce, " + expectedDir.getPath() + ")"));
   }

   @Test
   public void testEnclaveOverrideAndRootEnclaveLookup()
   {
      // ROS_SECURITY_ENCLAVE_OVERRIDE replaces the enclave for the directory lookup only
      ROS2SecurityConfiguration overridden = ROS2SecurityConfiguration.resolve("/",
                                                                               settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                                        "true",
                                                                                        jros2Settings.Key.SECURITY_STRATEGY,
                                                                                        "Enforce",
                                                                                        jros2Settings.Key.SECURITY_KEYSTORE,
                                                                                        keystorePath,
                                                                                        jros2Settings.Key.SECURITY_ENCLAVE_OVERRIDE,
                                                                                        LISTENER),
                                                                               () -> true);
      assertEquals(new File(keystorePath, "enclaves/talker_listener/listener"), overridden.getSecurityDirectory());

      // Enclave "/" maps to <keystore>/enclaves, which has no cert.pem: "couldn't find all security files"
      IllegalStateException exception = assertThrows(IllegalStateException.class, () -> ROS2SecurityConfiguration.resolve("/", enforce(keystorePath), () -> true));
      assertTrue(exception.getMessage().contains("couldn't find all security files"), exception.getMessage());
      assertTrue(exception.getMessage().contains("cert.pem"), exception.getMessage());

      assertEquals(new File("/ks/enclaves"), ROS2SecurityConfiguration.securityDirectory("/ks", "/"));
      assertEquals(new File("/ks/enclaves/a/b"), ROS2SecurityConfiguration.securityDirectory("/ks/", "/a/b"));
   }

   @Test
   public void testEnclaveOverrideRejectsPathTraversalAndInvalidNames()
   {
      for (String invalid : new String[] {"/../../etc", "/a/../b", "relative", "/bad name", "/a//b"})
      {
         assertThrows(IllegalArgumentException.class,
                      () -> ROS2SecurityConfiguration.resolve("/",
                                                              settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                       "true",
                                                                       jros2Settings.Key.SECURITY_STRATEGY,
                                                                       "Enforce",
                                                                       jros2Settings.Key.SECURITY_KEYSTORE,
                                                                       keystorePath,
                                                                       jros2Settings.Key.SECURITY_ENCLAVE_OVERRIDE,
                                                                       invalid),
                                                              () -> true),
                      "expected invalid enclave override to be rejected: " + invalid);
      }
   }

   @Test
   public void testEnforceFailsClosed(@TempDir Path tempDir) throws IOException
   {
      // No keystore
      IllegalStateException noKeystore = assertThrows(IllegalStateException.class,
                                                      () -> ROS2SecurityConfiguration.resolve(TALKER,
                                                                                              settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                                                       "true",
                                                                                                       jros2Settings.Key.SECURITY_STRATEGY,
                                                                                                       "Enforce"),
                                                                                              () -> true));
      assertTrue(noKeystore.getMessage().contains("ROS_SECURITY_KEYSTORE"));

      // Missing enclave directory (rcl: "SECURITY ERROR: directory '...' does not exist.")
      IllegalStateException noDirectory = assertThrows(IllegalStateException.class,
                                                       () -> ROS2SecurityConfiguration.resolve("/no/such/enclave", enforce(tempDir.toString()), () -> true));
      assertTrue(noDirectory.getMessage().contains("does not exist"), noDirectory.getMessage());

      // Missing files
      Path enclave = Files.createDirectories(tempDir.resolve("enclaves").resolve("e"));
      for (String file : new String[] {"identity_ca.cert.pem", "cert.pem", "key.pem", "permissions_ca.cert.pem", "governance.p7s"})
      {
         Files.writeString(enclave.resolve(file), "x");
      }
      IllegalStateException missing = assertThrows(IllegalStateException.class, () -> ROS2SecurityConfiguration.resolve("/e", enforce(tempDir.toString()), () -> true));
      assertTrue(missing.getMessage().contains("permissions.p7s"), missing.getMessage());

      // All files present but natives without DDS-Security
      Files.writeString(enclave.resolve("permissions.p7s"), "x");
      IllegalStateException noNativeSecurity = assertThrows(IllegalStateException.class,
                                                            () -> ROS2SecurityConfiguration.resolve("/e", enforce(tempDir.toString()), () -> false));
      assertTrue(noNativeSecurity.getMessage().contains("without DDS-Security"), noNativeSecurity.getMessage());

      // Everything present with security natives: enabled
      assertEquals(ROS2SecurityConfiguration.Status.ENABLED, ROS2SecurityConfiguration.resolve("/e", enforce(tempDir.toString()), () -> true).getStatus());
   }

   @Test
   public void testLegacyAlgorithmNamesFollowRosDistro(@TempDir Path tempDir) throws IOException
   {
      Path enclave = Files.createDirectories(tempDir.resolve("enclaves").resolve("e"));
      for (String file : new String[] {"identity_ca.cert.pem", "cert.pem", "key.pem", "permissions_ca.cert.pem", "governance.p7s", "permissions.p7s"})
      {
         Files.writeString(enclave.resolve(file), "x");
      }
      String keystore = tempDir.toString();

      for (String distro : new String[] {"foxy", "galactic", "humble"})
      {
         Map<String, String> properties = resolveEnforce(keystore, distro, null).getProperties();
         assertEquals("true", properties.get(ROS2SecurityConfiguration.LEGACY_AUTHENTICATION_ALGORITHMS), distro);
         assertEquals("true", properties.get(ROS2SecurityConfiguration.LEGACY_ACCESS_CONTROL_ALGORITHMS), distro);
         assertEquals(11, properties.size(), distro);
      }
      for (String distro : new String[] {null, "", "iron", "jazzy", "kilted", "lyrical", "rolling", "humbled"})
      {
         Map<String, String> properties = resolveEnforce(keystore, distro, "AUTO").getProperties();
         assertFalse(properties.containsKey(ROS2SecurityConfiguration.LEGACY_AUTHENTICATION_ALGORITHMS), String.valueOf(distro));
         assertFalse(properties.containsKey(ROS2SecurityConfiguration.LEGACY_ACCESS_CONTROL_ALGORITHMS), String.valueOf(distro));
         assertEquals(9, properties.size(), String.valueOf(distro));
      }

      // An explicit setting wins over ROS_DISTRO (case-insensitive)
      assertTrue(resolveEnforce(keystore, "jazzy", "true").getProperties().containsKey(ROS2SecurityConfiguration.LEGACY_ACCESS_CONTROL_ALGORITHMS));
      assertFalse(resolveEnforce(keystore, "humble", "FALSE").getProperties().containsKey(ROS2SecurityConfiguration.LEGACY_AUTHENTICATION_ALGORITHMS));
      assertTrue(resolveEnforce(keystore, "humble", "auto").getProperties().containsKey(ROS2SecurityConfiguration.LEGACY_AUTHENTICATION_ALGORITHMS));
      IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> resolveEnforce(keystore, "humble", "yes"));
      assertTrue(invalid.getMessage().contains("JROS2_SECURITY_LEGACY_ALGORITHMS"), invalid.getMessage());

      // Only secured participants get the properties
      ROS2SecurityConfiguration disabled = ROS2SecurityConfiguration.resolve("/e",
                                                                             settings(jros2Settings.Key.ROS_DISTRO,
                                                                                      "humble",
                                                                                      jros2Settings.Key.SECURITY_LEGACY_ALGORITHMS,
                                                                                      "true"),
                                                                             () -> true);
      assertEquals(ROS2SecurityConfiguration.Status.DISABLED, disabled.getStatus());
      assertTrue(disabled.getProperties().isEmpty());

      // The node printout says so
      ParticipantProfiles.Environment environment = new ParticipantProfiles.Environment(settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                                                 "true",
                                                                                                 jros2Settings.Key.SECURITY_STRATEGY,
                                                                                                 "Enforce",
                                                                                                 jros2Settings.Key.SECURITY_KEYSTORE,
                                                                                                 keystore,
                                                                                                 jros2Settings.Key.ROS_DISTRO,
                                                                                                 "humble"), new String[0], () -> true, false, host ->
      {
         throw new java.net.UnknownHostException(host);
      });
      ParticipantProfiles.ParticipantConfiguration configuration = ParticipantProfiles.build("p_legacy",
                                                                                             "talker",
                                                                                             0,
                                                                                             ROS2NodeOptions.defaults().enclave("/e"),
                                                                                             environment);
      String printout = ROS2NodePrintout.format(ROS2Node.class, configuration).toString();
      assertTrue(printout.contains("SROS2 security: enabled (Enforce, " + enclave + ", legacy algorithm names)"), printout);
   }

   private static ROS2SecurityConfiguration resolveEnforce(String keystore, String rosDistro, String legacySetting)
   {
      return ROS2SecurityConfiguration.resolve("/e",
                                               settings(jros2Settings.Key.SECURITY_ENABLE,
                                                        "true",
                                                        jros2Settings.Key.SECURITY_STRATEGY,
                                                        "Enforce",
                                                        jros2Settings.Key.SECURITY_KEYSTORE,
                                                        keystore,
                                                        jros2Settings.Key.ROS_DISTRO,
                                                        rosDistro,
                                                        jros2Settings.Key.SECURITY_LEGACY_ALGORITHMS,
                                                        legacySetting),
                                               () -> true);
   }

   @Test
   public void testEnforceFailsClosedWithCurrentNatives()
   {
      assumeTrue(!fastddsjava.hasSecurity(), "the loaded natives support DDS-Security");
      IllegalStateException exception = assertThrows(IllegalStateException.class,
                                                     () -> ROS2SecurityConfiguration.resolve(TALKER, enforce(keystorePath), fastddsjava::hasSecurity));
      assertTrue(exception.getMessage().contains("Enforce"), exception.getMessage());

      System.setProperty(jros2Settings.Key.SECURITY_ENABLE.property, "true");
      System.setProperty(jros2Settings.Key.SECURITY_STRATEGY.property, "Enforce");
      System.setProperty(jros2Settings.Key.SECURITY_KEYSTORE.property, keystorePath);
      assertThrows(IllegalStateException.class, () -> new ROS2Node("sros2_enforce_node", ROS2NodeOptions.defaults().enclave(TALKER)).close());
   }

   @Test
   public void testPermissiveWarnsAndRunsUnsecured()
   {
      List<String> logged = new ArrayList<>();
      Handler handler = new Handler()
      {
         @Override
         public void publish(LogRecord record)
         {
            if (record.getLevel().intValue() >= Level.WARNING.intValue())
            {
               logged.add(record.getMessage());
            }
         }

         @Override
         public void flush()
         {
         }

         @Override
         public void close()
         {
         }
      };

      Function<jros2Settings.Key, String> permissive = settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                "true",
                                                                jros2Settings.Key.SECURITY_STRATEGY,
                                                                "Permissive",
                                                                jros2Settings.Key.SECURITY_KEYSTORE,
                                                                "/no/such/keystore");
      ROS2SecurityConfiguration configuration = ROS2SecurityConfiguration.resolve(TALKER, permissive, () -> true);
      assertEquals(ROS2SecurityConfiguration.Status.PERMISSIVE_UNSECURED, configuration.getStatus());
      assertTrue(configuration.getProperties().isEmpty());
      assertEquals(1, configuration.getWarnings().size());
      assertTrue(configuration.getWarnings().get(0).contains("WITHOUT security"));

      for (String strategy : new String[] {null, "", "enforce", "ENFORCE"})
      {
         assertEquals(ROS2SecurityConfiguration.Status.PERMISSIVE_UNSECURED,
                      ROS2SecurityConfiguration.resolve(TALKER,
                                                        settings(jros2Settings.Key.SECURITY_ENABLE, "true", jros2Settings.Key.SECURITY_STRATEGY, strategy),
                                                        () -> true).getStatus());
      }

      jros2.getLogger().addHandler(handler);
      try
      {
         System.setProperty(jros2Settings.Key.SECURITY_ENABLE.property, "true");
         System.setProperty(jros2Settings.Key.SECURITY_STRATEGY.property, "Permissive");
         System.setProperty(jros2Settings.Key.SECURITY_KEYSTORE.property, "/no/such/keystore");
         ROS2Node node = new ROS2Node("sros2_permissive_node", ROS2NodeOptions.defaults().enclave(TALKER));
         node.close();
      }
      finally
      {
         jros2.getLogger().removeHandler(handler);
      }
      assertTrue(logged.stream().anyMatch(message -> message.contains("WITHOUT security")), logged.toString());
   }

   @Test
   public void testPkcs11AndCrlAndLogging(@TempDir Path tempDir) throws IOException
   {
      Path enclave = Files.createDirectories(tempDir.resolve("enclaves"));
      for (String file : new String[] {"identity_ca.cert.pem", "cert.pem", "permissions_ca.cert.pem", "governance.p7s", "permissions.p7s", "crl.pem"})
      {
         Files.writeString(enclave.resolve(file), "x");
      }
      Files.writeString(enclave.resolve("key.p11"), "  pkcs11:object=key;type=private  trailing\n");
      Files.writeString(enclave.resolve("cert.p11"), "not-a-pkcs11-uri");

      Function<jros2Settings.Key, String> withLogging = settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                 "true",
                                                                 jros2Settings.Key.SECURITY_KEYSTORE,
                                                                 tempDir.toString(),
                                                                 jros2Settings.Key.SECURITY_LOG_FILE,
                                                                 "/tmp/sec.log",
                                                                 jros2Settings.Key.SECURITY_LOG_PUBLISH,
                                                                 "false",
                                                                 jros2Settings.Key.SECURITY_LOG_VERBOSITY,
                                                                 "warn");
      ROS2SecurityConfiguration configuration = ROS2SecurityConfiguration.resolve("/", withLogging, () -> true);
      Map<String, String> properties = configuration.getProperties();
      assertFalse(configuration.isEnforce());
      assertEquals("pkcs11:object=key;type=private", properties.get("dds.sec.auth.builtin.PKI-DH.private_key"));
      String enclaveUri = "file://" + enclave.toString().replace('\\', '/');
      assertEquals(enclaveUri + "/cert.pem", properties.get("dds.sec.auth.builtin.PKI-DH.identity_certificate"));
      assertEquals(enclaveUri + "/crl.pem", properties.get("dds.sec.auth.builtin.PKI-DH.identity_crl"));
      assertEquals("/tmp/sec.log", properties.get("dds.sec.log.builtin.DDS_LogTopic.log_file"));
      assertEquals("false", properties.get("dds.sec.log.builtin.DDS_LogTopic.distribute"));
      assertEquals("WARNING_LEVEL", properties.get("dds.sec.log.builtin.DDS_LogTopic.logging_level"));
      assertEquals("builtin.DDS_LogTopic", properties.get("dds.sec.log.plugin"));
      List<String> names = new ArrayList<>(properties.keySet());
      assertEquals("dds.sec.log.plugin", names.get(names.size() - 1));

      assertThrows(IllegalArgumentException.class,
                   () -> ROS2SecurityConfiguration.resolve("/",
                                                           settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                    "true",
                                                                    jros2Settings.Key.SECURITY_KEYSTORE,
                                                                    tempDir.toString(),
                                                                    jros2Settings.Key.SECURITY_LOG_PUBLISH,
                                                                    "yes"),
                                                           () -> true));
      assertThrows(IllegalArgumentException.class,
                   () -> ROS2SecurityConfiguration.resolve("/",
                                                           settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                    "true",
                                                                    jros2Settings.Key.SECURITY_KEYSTORE,
                                                                    tempDir.toString(),
                                                                    jros2Settings.Key.SECURITY_LOG_VERBOSITY,
                                                                    "LOUD"),
                                                           () -> true));
      for (String[] mapping : new String[][] {{"FATAL", "EMERGENCY_LEVEL"}, {"error", "ERROR_LEVEL"}, {"INFO", "INFORMATIONAL_LEVEL"}, {"Debug", "DEBUG_LEVEL"}})
      {
         assertEquals(mapping[1],
                      ROS2SecurityConfiguration.resolve("/",
                                                        settings(jros2Settings.Key.SECURITY_ENABLE,
                                                                 "true",
                                                                 jros2Settings.Key.SECURITY_KEYSTORE,
                                                                 tempDir.toString(),
                                                                 jros2Settings.Key.SECURITY_LOG_VERBOSITY,
                                                                 mapping[0]),
                                                        () -> true).getProperties().get("dds.sec.log.builtin.DDS_LogTopic.logging_level"));
      }
   }

   /**
    * End-to-end encrypted jros2-to-jros2 communication with PKI-DH authentication, signed governance/permissions, and
    * AES-GCM encryption. Runs on every platform with DDS-Security natives and {@code openssl} (no ROS 2 CLI needed).
    */
   @Test
   @Timeout(60)
   public void testSecureJros2ToJros2PubSub() throws Exception
   {
      assumeTrue(realCryptoKeystore, "openssl CLI unavailable to generate SROS2 keystore");
      assumeTrue(fastddsjava.hasSecurity(), "natives without DDS-Security");

      System.setProperty(jros2Settings.Key.SECURITY_ENABLE.property, "true");
      System.setProperty(jros2Settings.Key.SECURITY_STRATEGY.property, "Enforce");
      System.setProperty(jros2Settings.Key.SECURITY_KEYSTORE.property, keystorePath);

      ROS2Node talker = new ROS2Node("sros2_talker", ROS2NodeOptions.defaults().enclave(TALKER));
      ROS2Node listener = new ROS2Node("sros2_listener", ROS2NodeOptions.defaults().enclave(LISTENER));
      try
      {
         ROS2Topic<std_msgs.String_> topic = new ROS2Topic<>(PubSubTestTools.uniqueTopicName("sros2_secure"), std_msgs.String_.class);
         CountDownLatch received = new CountDownLatch(1);
         AtomicReference<String> payload = new AtomicReference<>();
         ROS2Subscription<std_msgs.String_> sub = listener.createSubscription(topic, reader ->
         {
            std_msgs.String_ msg = reader.read();
            if (msg != null)
            {
               payload.set(msg.getDataAsString());
               received.countDown();
            }
         }, ROS2QoSProfile.RELIABLE);
         ROS2Publisher<std_msgs.String_> pub = talker.createPublisher(topic, ROS2QoSProfile.RELIABLE);
         assertTrue(pub.waitForSubscription(15_000), "secure publisher did not match secure subscription");
         assertTrue(sub.waitForPublisher(15_000), "secure subscription did not match secure publisher");

         std_msgs.String_ message = new std_msgs.String_();
         message.setData("encrypted hello");
         for (int i = 0; i < 50 && received.getCount() > 0; ++i)
         {
            pub.publish(message);
            received.await(100, TimeUnit.MILLISECONDS);
         }
         assertEquals("encrypted hello", payload.get());
      }
      finally
      {
         listener.close();
         talker.close();
      }
   }

   /**
    * Secure interop: a jros2 talker in enclave /talker_listener/talker and a ROS 2 C++ listener in /talker_listener/listener,
    * both with ROS_SECURITY_STRATEGY=Enforce. Needs natives built with DDS-Security, {@code openssl}, and a ROS 2 installation
    * with demo_nodes_cpp.
    */
   @Test
   @Timeout(120)
   public void testSecureInteropWithROS2Listener() throws Exception
   {
      assumeTrue(realCryptoKeystore, "openssl CLI unavailable to generate SROS2 keystore");
      assumeTrue(fastddsjava.hasSecurity(), "natives without DDS-Security");
      assumeTrue(ROS2TestTools.isROS2CLIAvailable(), "no ROS 2 CLI");
      assumeTrue(!ROS2TestTools.ROS_DISTRO.equals("foxy") && !ROS2TestTools.ROS_DISTRO.equals("galactic"),
                 "no secure interop between Fast-DDS 3 and the Fast-DDS of " + ROS2TestTools.ROS_DISTRO);

      System.setProperty(jros2Settings.Key.SECURITY_ENABLE.property, "true");
      System.setProperty(jros2Settings.Key.SECURITY_STRATEGY.property, "Enforce");
      System.setProperty(jros2Settings.Key.SECURITY_KEYSTORE.property, keystorePath);

      ROS2Node node = new ROS2Node("talker", ROS2NodeOptions.defaults().enclave(TALKER));
      ROS2Publisher<std_msgs.String_> publisher = node.createPublisher(new ROS2Topic<>("/chatter", std_msgs.String_.class));
      ROS2Node exampleInterfacesNode = new ROS2Node("talker_example_interfaces", ROS2NodeOptions.defaults().enclave(TALKER));
      ROS2Publisher<example_interfaces.String_> exampleInterfacesPublisher = exampleInterfacesNode.createPublisher(new ROS2Topic<>("/chatter",
                                                                                                                                  example_interfaces.String_.class));

      ProcessBuilder processBuilder = new ProcessBuilder("bash",
                                                         "-c",
                                                         "source /opt/ros/" + ROS2TestTools.ROS_DISTRO + "/setup.bash && exec ros2 run demo_nodes_cpp listener --ros-args --enclave "
                                                         + LISTENER);
      processBuilder.environment().put("ROS_DOMAIN_ID", String.valueOf(node.getDomainId()));
      processBuilder.environment().put("ROS_SECURITY_ENABLE", "true");
      processBuilder.environment().put("ROS_SECURITY_STRATEGY", "Enforce");
      processBuilder.environment().put("ROS_SECURITY_KEYSTORE", keystorePath);
      processBuilder.environment().put("RMW_IMPLEMENTATION", "rmw_fastrtps_cpp");
      processBuilder.redirectErrorStream(true);
      Process listener = processBuilder.start();
      AtomicBoolean heard = new AtomicBoolean();
      Thread reader = new Thread(() ->
      {
         try (BufferedReader output = new BufferedReader(new InputStreamReader(listener.getInputStream(), StandardCharsets.UTF_8)))
         {
            String line;
            while ((line = output.readLine()) != null)
            {
               System.out.println("[secure listener] " + line);
               if (line.contains("I heard: [secure hello"))
               {
                  heard.set(true);
               }
            }
         }
         catch (IOException ignored)
         {
         }
      });
      reader.setDaemon(true);
      reader.start();

      try
      {
         std_msgs.String_ message = new std_msgs.String_();
         example_interfaces.String_ exampleInterfacesMessage = new example_interfaces.String_();
         long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
         int count = 0;
         while (!heard.get() && System.nanoTime() - deadline < 0)
         {
            message.getData().setLength(0);
            message.getData().append("secure hello ").append(count);
            publisher.publish(message);
            exampleInterfacesMessage.getData().setLength(0);
            exampleInterfacesMessage.getData().append("secure hello ").append(count++);
            exampleInterfacesPublisher.publish(exampleInterfacesMessage);
            Thread.sleep(200);
         }
         assertTrue(heard.get(), "The secure ROS 2 listener did not receive the jros2 talker's messages");
      }
      finally
      {
         listener.destroy();
         listener.waitFor(10, TimeUnit.SECONDS);
         listener.destroyForcibly();
         exampleInterfacesNode.close();
         node.close();
      }
   }
}
