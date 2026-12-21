package us.ihmc.fastddsjava.profiles;

import us.ihmc.fastddsjava.fastddsjavaException;
import us.ihmc.fastddsjava.library.fastddsjavaNativeLibrary;
import us.ihmc.fastddsjava.profiles.gen.ThreadSettingsType;
import us.ihmc.fastddsjava.profiles.gen.TransportDescriptorListType;
import us.ihmc.fastddsjava.profiles.gen.TransportDescriptorType;
import us.ihmc.fastddsjava.profiles.gen.TransportDescriptorType.InterfaceWhiteList;

import java.io.File;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Factory methods for creating and configuring Fast-DDS {@link TransportDescriptorType} instances.
 * Supports UDPv4, UDPv6, TCPv4, TCPv6, and SHM (Shared Memory) transports with optional interface whitelisting.
 *
 * @see <a href="https://fast-dds.docs.eprosima.com/en/v3.6.2/fastdds/transport/transport.html">Fast-DDS Transport Layer</a>
 * @see <a href="https://fast-dds.docs.eprosima.com/en/v3.6.2/fastdds/transport/whitelist.html">Fast-DDS Interface Whitelist</a>
 */
public final class TransportDescriptorTypeTools
{
   /**
    * Result of transport configuration, containing the transports to use and whether builtin transports should be used.
    */
   public static class TransportConfiguration
   {
      private final TransportDescriptorType[] transports;
      private final boolean useBuiltinTransports;
      private final boolean shouldAddToXml;

      public TransportConfiguration(TransportDescriptorType[] transports, boolean useBuiltinTransports, boolean shouldAddToXml)
      {
         this.transports = transports;
         this.useBuiltinTransports = useBuiltinTransports;
         this.shouldAddToXml = shouldAddToXml;
      }

      public TransportDescriptorType[] getTransports()
      {
         return transports;
      }

      public boolean shouldUseBuiltinTransports()
      {
         return useBuiltinTransports;
      }

      public boolean shouldAddToXml()
      {
         return shouldAddToXml;
      }
   }

   /*
    * Atomic counter for transport ID generation
    */
   private static final AtomicLong transportIdCounter = new AtomicLong(0);

   /*
    * Cached transport descriptors (shared across all nodes to avoid Fast-DDS XML conflicts)
    */
   private static final Object transportCacheLock = new Object();
   private static String cachedWhitelistKey = null;
   private static TransportDescriptorType[] cachedTransports = null;

   /*
    * Transport descriptor cache by configuration (type + whitelist)
    */
   private static final Map<String, TransportDescriptorType> descriptorCache = new HashMap<>();

   /*
    * Track which transport IDs have been registered in XML profiles to avoid duplicates
    */
   private static final java.util.Set<String> registeredTransportIds = new java.util.HashSet<>();

   /*
    * Transport IDs that ensureRegistered() has loaded into Fast-DDS
    */
   private static final java.util.Set<String> loadedTransportIds = new java.util.HashSet<>();

   /*
    * Derived descriptors (deriveVariant) by base ID and settings
    */
   private static final Map<String, TransportDescriptorType> variantCache = new HashMap<>();

   /**
    * Create a UDPv4 transport descriptor.
    *
    * @return UDPv4 transport descriptor with auto-generated transport ID
    */
   public static TransportDescriptorType createUDPv4Descriptor()
   {
      return createCachedDescriptor("UDPv4", null);
   }

   /**
    * Create a UDPv6 transport descriptor.
    *
    * @return UDPv6 transport descriptor with auto-generated transport ID
    */
   public static TransportDescriptorType createUDPv6Descriptor()
   {
      return createCachedDescriptor("UDPv6", null);
   }

   /**
    * Create a TCPv4 transport descriptor.
    *
    * @return TCPv4 transport descriptor with auto-generated transport ID
    */
   public static TransportDescriptorType createTCPv4Descriptor()
   {
      return createCachedDescriptor("TCPv4", null);
   }

   /**
    * Create a TCPv6 transport descriptor.
    *
    * @return TCPv6 transport descriptor with auto-generated transport ID
    */
   public static TransportDescriptorType createTCPv6Descriptor()
   {
      return createCachedDescriptor("TCPv6", null);
   }

   /**
    * Create a Shared Memory (SHM) transport descriptor.
    * <p>
    * SHM provides zero-copy communication between processes on the same machine.
    * On Windows, check {@link #SHM_TRANSPORT_AVAILABLE_ON_WINDOWS} before use.
    *
    * @return SHM transport descriptor with auto-generated transport ID
    */
   public static TransportDescriptorType createSHMDescriptor()
   {
      return createCachedDescriptor("SHM", null);
   }

   /**
    * Create a UDPv4 transport with interface whitelist.
    *
    * @param interfaceWhitelist IP addresses (e.g., "192.168.1.100"), CIDR ranges (e.g., "192.168.1.0/24"),
    *                           or interface names (e.g., "eth0", "wlan0")
    * @return UDPv4 transport descriptor with whitelist applied
    */
   public static TransportDescriptorType createUDPv4Transport(String... interfaceWhitelist)
   {
      String whitelistKey = interfaceWhitelist != null && interfaceWhitelist.length > 0
            ? String.join(",", interfaceWhitelist) : null;
      return createCachedDescriptor("UDPv4", whitelistKey);
   }

   /**
    * Create a UDPv6 transport with interface whitelist.
    *
    * @param interfaceWhitelist IPv6 addresses (e.g., "fe80::1"), CIDR ranges (e.g., "fe80::/10"),
    *                           or interface names (e.g., "eth0", "wlan0")
    * @return UDPv6 transport descriptor with whitelist applied
    */
   public static TransportDescriptorType createUDPv6Transport(String... interfaceWhitelist)
   {
      String whitelistKey = interfaceWhitelist != null && interfaceWhitelist.length > 0
            ? String.join(",", interfaceWhitelist) : null;
      return createCachedDescriptor("UDPv6", whitelistKey);
   }

   /**
    * Create a SHM (Shared Memory) transport descriptor.
    *
    * @return SHM transport descriptor
    */
   public static TransportDescriptorType createSHMTransport()
   {
      return createSHMDescriptor();
   }

   /**
    * Create or retrieve cached transport descriptor with atomic ID generation.
    *
    * @param type transport type (UDPv4, UDPv6, TCPv4, TCPv6, SHM)
    * @param whitelistKey comma-separated whitelist entries, or null for no whitelist
    * @return cached or newly created transport descriptor
    */
   private static TransportDescriptorType createCachedDescriptor(String type, String whitelistKey)
   {
      String cacheKey = type + (whitelistKey != null ? ":" + whitelistKey : "");

      synchronized (descriptorCache)
      {
         TransportDescriptorType cached = descriptorCache.get(cacheKey);
         if (cached != null)
         {
            return cached;
         }

         // Create new descriptor
         TransportDescriptorType descriptor = new TransportDescriptorType();
         descriptor.setTransportId("transport_" + transportIdCounter.getAndIncrement());
         descriptor.setType(type);

         // Apply whitelist if provided
         if (whitelistKey != null && !type.equals("SHM"))
         {
            String[] whitelist = whitelistKey.split(",");
            InterfaceWhiteList whiteList = new InterfaceWhiteList();
            for (String entry : whitelist)
            {
               whiteList.getAddressOrInterface().add(entry);
            }
            descriptor.setInterfaceWhiteList(whiteList);
         }

         descriptorCache.put(cacheKey, descriptor);
         return descriptor;
      }
   }

   /**
    * Configure transports based on custom transports and interface whitelist settings.
    * This method handles the logic for determining whether to use builtin transports, custom transports,
    * or create transports from an interface whitelist.
    * <p>
    * {@link TransportConfiguration#shouldAddToXml()} is true when at least one of the returned transports has not been
    * returned for adding to an XML profile before (also after the interface whitelist changed). jros2 itself uses
    * {@link #selectTransports} and {@link #ensureRegistered} instead, which register the descriptors with Fast-DDS before any
    * participant profile references them.
    *
    * @param customTransports   optional custom transport descriptors (null/empty to auto-configure)
    * @param interfaceWhitelist optional interface whitelist (null/empty for no restrictions)
    * @return TransportConfiguration containing the transports to use and builtin transport flag
    */
   public static TransportConfiguration configureTransports(TransportDescriptorType[] customTransports, String[] interfaceWhitelist)
   {
      TransportDescriptorType[] transports = selectTransports(customTransports, interfaceWhitelist);
      if (transports == null)
      {
         return new TransportConfiguration(null, true, false);
      }

      boolean shouldAddToXml = false;
      synchronized (registeredTransportIds)
      {
         for (TransportDescriptorType transport : transports)
         {
            // Every transport must be checked (and recorded), not only the first: after a whitelist change the new
            // UDP descriptor is unregistered while the shared SHM descriptor already is.
            if (registeredTransportIds.add(transport.getTransportId()))
            {
               shouldAddToXml = true;
            }
         }
      }
      return new TransportConfiguration(transports, false, shouldAddToXml);
   }

   /**
    * Selects the transports a participant uses.
    * <ul>
    *    <li>Custom transports: returned as given; the interface whitelist (if any) is applied to every non-SHM descriptor.</li>
    *    <li>Interface whitelist only: a UDPv4 descriptor restricted to the whitelist (loopback is added automatically) and an
    *    SHM descriptor.</li>
    *    <li>Neither on Android: a single UDPv4 descriptor (SHM is unreliable on Android).</li>
    *    <li>Neither elsewhere: null, meaning the Fast-DDS builtin transports (SHM and UDPv4).</li>
    * </ul>
    * Descriptors are cached, so the same configuration always yields the same transport IDs.
    *
    * @param customTransports   optional custom transport descriptors (null/empty to auto-configure)
    * @param interfaceWhitelist optional interface whitelist (null/empty for no restrictions)
    * @return the transports, or null to use the Fast-DDS builtin transports
    */
   public static TransportDescriptorType[] selectTransports(TransportDescriptorType[] customTransports, String[] interfaceWhitelist)
   {
      return selectTransports(customTransports, interfaceWhitelist, isAndroid());
   }

   /**
    * Same as {@link #selectTransports(TransportDescriptorType[], String[])} with an explicit platform.
    *
    * @param android whether to apply the Android defaults (UDPv4 only) instead of the Fast-DDS builtin transports
    */
   public static TransportDescriptorType[] selectTransports(TransportDescriptorType[] customTransports, String[] interfaceWhitelist, boolean android)
   {
      // Expand and validate whitelist
      if (interfaceWhitelist != null && interfaceWhitelist.length > 0)
      {
         interfaceWhitelist = expandInterfaceWhitelist(interfaceWhitelist);
      }

      boolean hasCustomTransports = customTransports != null && customTransports.length > 0;
      boolean hasWhitelist = interfaceWhitelist != null && interfaceWhitelist.length > 0;

      // Custom transports with optional whitelist
      if (hasCustomTransports)
      {
         TransportDescriptorType[] result = customTransports.clone();
         if (hasWhitelist)
         {
            String whitelistKey = String.join(",", interfaceWhitelist);
            for (int i = 0; i < result.length; ++i)
            {
               TransportDescriptorType transport = result[i];
               if (!"SHM".equals(transport.getType()))
               {
                  // Clone so cached or caller-owned descriptors are never mutated in place.
                  result[i] = deriveWhitelistedVariant(transport, whitelistKey, interfaceWhitelist);
               }
            }
         }
         return result;
      }

      // Whitelist without custom transports - one UDPv4 with the whitelist, plus SHM
      if (hasWhitelist)
      {
         return createWhitelistedTransports(interfaceWhitelist);
      }

      // No custom transports or whitelist - use builtin (UDPv4 only on Android; SHM is unreliable there)
      if (android)
      {
         return new TransportDescriptorType[] {createUDPv4Descriptor()};
      }
      return null;
   }

   /**
    * Makes sure Fast-DDS knows every given transport descriptor: descriptors that were not registered by this method before are
    * loaded in their own {@code <transport_descriptors>} XML document, under a lock, before this method returns. A participant
    * profile loaded afterward can therefore reference them by ID, also when several participants are created concurrently.
    * <p>
    * Fast-DDS keeps transport descriptors in a global map keyed by ID (first registration wins), so a descriptor must not be
    * changed after it was registered; use {@link #deriveVariant} to create a modified copy with a new ID.
    *
    * @param transports the descriptors a participant profile references
    * @throws fastddsjavaException if Fast-DDS rejects the descriptors
    */
   public static void ensureRegistered(TransportDescriptorType... transports) throws fastddsjavaException
   {
      if (transports == null || transports.length == 0)
      {
         return;
      }
      synchronized (loadedTransportIds)
      {
         TransportDescriptorListType newTransports = new TransportDescriptorListType();
         java.util.Set<String> pendingIds = new java.util.HashSet<>();
         for (TransportDescriptorType transport : transports)
         {
            String id = transport.getTransportId();
            if (!loadedTransportIds.contains(id) && pendingIds.add(id))
            {
               newTransports.getTransportDescriptor().add(transport);
            }
         }
         if (newTransports.getTransportDescriptor().isEmpty())
         {
            return;
         }

         ProfilesXML profilesXML = new ProfilesXML();
         profilesXML.addTransportDescriptorsProfile(newTransports);
         profilesXML.load();

         for (TransportDescriptorType transport : newTransports.getTransportDescriptor())
         {
            loadedTransportIds.add(transport.getTransportId());
         }
      }
   }

   /**
    * @param transportId a transport ID
    * @return whether {@link #ensureRegistered} has registered a descriptor with this ID with Fast-DDS
    */
   public static boolean isRegistered(String transportId)
   {
      synchronized (loadedTransportIds)
      {
         return loadedTransportIds.contains(transportId);
      }
   }

   /**
    * Returns a copy of {@code base} with a new transport ID and the given settings, or {@code base} itself when no setting
    * differs. Copies are cached per base ID and settings, so the same request returns the same descriptor (and ID).
    * The base descriptor is never modified.
    *
    * @param base                    the descriptor to derive from
    * @param maxInitialPeersRange    the {@code maxInitialPeersRange} of the copy, or null to keep the base value
    * @param defaultReceptionThreads the {@code default_reception_threads} of the copy, or null to keep the base value
    * @return {@code base} or a cached copy
    */
   public static TransportDescriptorType deriveVariant(TransportDescriptorType base, Long maxInitialPeersRange, ThreadSettingsType defaultReceptionThreads)
   {
      boolean changePeersRange = maxInitialPeersRange != null && !maxInitialPeersRange.equals(base.getMaxInitialPeersRange());
      if (!changePeersRange && defaultReceptionThreads == null)
      {
         return base;
      }

      StringBuilder key = new StringBuilder(base.getTransportId());
      key.append("|mipr=").append(changePeersRange ? maxInitialPeersRange : base.getMaxInitialPeersRange());
      key.append("|thr=");
      if (defaultReceptionThreads != null)
      {
         key.append(defaultReceptionThreads.getSchedulingPolicy()).append(',').append(defaultReceptionThreads.getPriority()).append(',');
         key.append(defaultReceptionThreads.getAffinity()).append(',').append(defaultReceptionThreads.getStackSize());
      }
      String cacheKey = key.toString();

      synchronized (variantCache)
      {
         TransportDescriptorType cached = variantCache.get(cacheKey);
         if (cached != null)
         {
            return cached;
         }

         TransportDescriptorType variant = copyOf(base, base.getTransportId() + "_v" + transportIdCounter.getAndIncrement());
         if (changePeersRange)
         {
            variant.setMaxInitialPeersRange(maxInitialPeersRange);
         }
         if (defaultReceptionThreads != null)
         {
            variant.setDefaultReceptionThreads(defaultReceptionThreads);
         }
         variantCache.put(cacheKey, variant);
         return variant;
      }
   }

   /**
    * @param descriptor     the descriptor to copy
    * @param newTransportId the transport ID of the copy
    * @return a shallow copy of every field of {@code descriptor} with {@code newTransportId}
    */
   public static TransportDescriptorType copyOf(TransportDescriptorType descriptor, String newTransportId)
   {
      TransportDescriptorType copy = new TransportDescriptorType();
      copy.setTransportId(newTransportId);
      copy.setType(descriptor.getType());
      copy.setSendBufferSize(descriptor.getSendBufferSize());
      copy.setReceiveBufferSize(descriptor.getReceiveBufferSize());
      copy.setMaxMessageSize(descriptor.getMaxMessageSize());
      copy.setMaxInitialPeersRange(descriptor.getMaxInitialPeersRange());
      copy.setInterfaceWhiteList(descriptor.getInterfaceWhiteList());
      copy.setNetmaskFilter(descriptor.getNetmaskFilter());
      copy.setInterfaces(descriptor.getInterfaces());
      copy.setTTL(descriptor.getTTL());
      copy.setNonBlockingSend(descriptor.isNonBlockingSend());
      copy.setOutputPort(descriptor.getOutputPort());
      copy.setWanAddr(descriptor.getWanAddr());
      copy.setKeepAliveFrequencyMs(descriptor.getKeepAliveFrequencyMs());
      copy.setKeepAliveTimeoutMs(descriptor.getKeepAliveTimeoutMs());
      copy.setMaxLogicalPort(descriptor.getMaxLogicalPort());
      copy.setLogicalPortRange(descriptor.getLogicalPortRange());
      copy.setLogicalPortIncrement(descriptor.getLogicalPortIncrement());
      copy.setListeningPorts(descriptor.getListeningPorts());
      copy.setCalculateCrc(descriptor.isCalculateCrc());
      copy.setCheckCrc(descriptor.isCheckCrc());
      copy.setEnableTcpNodelay(descriptor.isEnableTcpNodelay());
      copy.setTls(descriptor.getTls());
      copy.setKeepAliveThread(descriptor.getKeepAliveThread());
      copy.setAcceptThread(descriptor.getAcceptThread());
      copy.setTcpNegotiationTimeout(descriptor.getTcpNegotiationTimeout());
      copy.setSegmentSize(descriptor.getSegmentSize());
      copy.setPortQueueCapacity(descriptor.getPortQueueCapacity());
      copy.setHealthyCheckTimeoutMs(descriptor.getHealthyCheckTimeoutMs());
      copy.setRtpsDumpFile(descriptor.getRtpsDumpFile());
      copy.setDefaultReceptionThreads(descriptor.getDefaultReceptionThreads());
      copy.setReceptionThreads(descriptor.getReceptionThreads());
      copy.setDumpThread(descriptor.getDumpThread());
      return copy;
   }

   private static TransportDescriptorType deriveWhitelistedVariant(TransportDescriptorType base, String whitelistKey, String[] interfaceWhitelist)
   {
      String cacheKey = base.getTransportId() + "|wl=" + whitelistKey;
      synchronized (variantCache)
      {
         TransportDescriptorType cached = variantCache.get(cacheKey);
         if (cached != null)
         {
            return cached;
         }
         TransportDescriptorType copy = copyOf(base, base.getTransportId() + "_wl" + transportIdCounter.getAndIncrement());
         setInterfacesWhitelist(copy, interfaceWhitelist);
         variantCache.put(cacheKey, copy);
         return copy;
      }
   }

   /**
    * @return whether the current JVM is Android's runtime
    */
   public static boolean isAndroid()
   {
      return fastddsjavaNativeLibrary.isAndroid();
   }

   /**
    * Create a UDPv4 transport with the given interface whitelist, plus SHM for local communication.
    */
   private static TransportDescriptorType[] createWhitelistedTransports(String[] interfaceWhitelist)
   {
      String whitelistKey = String.join(",", interfaceWhitelist);

      synchronized (transportCacheLock)
      {
         if (cachedTransports == null || !whitelistKey.equals(cachedWhitelistKey))
         {
            cachedTransports = new TransportDescriptorType[] {createUDPv4Transport(interfaceWhitelist), createSHMTransport()};
            cachedWhitelistKey = whitelistKey;
         }
         return cachedTransports;
      }
   }

   /**
    * Configure interface whitelist for a transport descriptor.
    * Restricts communication to specific network interfaces or IP address ranges.
    * <p>
    * Supports IP addresses ("192.168.1.100"), CIDR notation ("192.168.1.0/24"),
    * and interface names ("eth0", "wlan0", "lo"). When an interface name is specified,
    * Fast-DDS binds to all IP addresses on that interface.
    *
    * @param descriptor         transport descriptor to configure (must not be SHM type)
    * @param interfaceWhitelist addresses or interface names to whitelist (null/empty clears whitelist)
    * @throws IllegalArgumentException if called on SHM transport type
    */
   public static void setInterfacesWhitelist(TransportDescriptorType descriptor, String... interfaceWhitelist)
   {
      if (descriptor.getType().equals("SHM"))
      {
         throw new IllegalArgumentException("Cannot set interface whitelist for SHM transport");
      }

      if (interfaceWhitelist == null || interfaceWhitelist.length == 0)
      {
         descriptor.setInterfaceWhiteList(null);
      }
      else
      {
         InterfaceWhiteList whiteList = new InterfaceWhiteList();
         for (String entry : interfaceWhitelist)
         {
            whiteList.getAddressOrInterface().add(entry);
         }
         descriptor.setInterfaceWhiteList(whiteList);
      }
   }

   /**
    * Expands interface whitelist by converting CIDR notation to IP addresses.
    * Automatically adds loopback (127.0.0.1) for local discovery.
    *
    * @param interfaceWhitelist IP addresses, CIDR ranges, or interface names
    * @return expanded whitelist with CIDR resolved and loopback added
    * @throws IllegalArgumentException if CIDR notation is invalid
    */
   public static String[] expandInterfaceWhitelist(String[] interfaceWhitelist)
   {
      List<String> expanded = new ArrayList<>();
      boolean hasLoopback = false;

      for (String entry : interfaceWhitelist)
      {
         entry = entry.trim();

         if (isLoopback(entry))
         {
            hasLoopback = true;
         }

         if (entry.contains("/"))
         {
            expandCIDR(entry, expanded);
            if (entry.startsWith("127."))
            {
               hasLoopback = true;
            }
         }
         else if (!expanded.contains(entry))
         {
            expanded.add(entry);
         }
      }

      // Auto-add loopback for local discovery
      if (!hasLoopback && !expanded.isEmpty())
      {
         expanded.add("127.0.0.1");
      }

      if (expanded.isEmpty())
      {
         throw new IllegalArgumentException("Interface whitelist expansion resulted in no entries");
      }

      return expanded.toArray(new String[0]);
   }

   private static boolean isLoopback(String entry)
   {
      return entry.equals("127.0.0.1") || entry.equals("localhost") || entry.equals("lo") || entry.startsWith("127.");
   }

   private static void expandCIDR(String cidr, List<String> result)
   {
      String[] parts = cidr.split("/");
      if (parts.length != 2)
      {
         throw new IllegalArgumentException("Invalid CIDR notation: " + cidr);
      }

      try
      {
         InetAddress networkAddress = InetAddress.getByName(parts[0]);
         int prefixLength = Integer.parseInt(parts[1]);

         if (prefixLength < 0 || prefixLength > 32)
         {
            throw new IllegalArgumentException("Invalid CIDR prefix: " + prefixLength + " (must be 0-32)");
         }

         findIPsInCIDR(networkAddress, prefixLength, result);
      }
      catch (UnknownHostException e)
      {
         throw new IllegalArgumentException("Invalid IP in CIDR: " + parts[0], e);
      }
      catch (NumberFormatException e)
      {
         throw new IllegalArgumentException("Invalid CIDR prefix: " + parts[1], e);
      }
      catch (SocketException e)
      {
         throw new IllegalArgumentException("Failed to enumerate interfaces for CIDR: " + cidr, e);
      }
   }

   private static void findIPsInCIDR(InetAddress networkAddress, int prefixLength, List<String> result) throws SocketException
   {
      byte[] networkBytes = networkAddress.getAddress();
      if (networkBytes.length != 4)
      {
         throw new IllegalArgumentException("Only IPv4 CIDR ranges are supported: " + networkAddress.getHostAddress() + "/" + prefixLength);
      }
      int mask = prefixLength == 0 ? 0 : (0xffffffff << (32 - prefixLength));
      byte[] maskBytes = {(byte) (mask >>> 24), (byte) (mask >>> 16), (byte) (mask >>> 8), (byte) mask};

      Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
      while (interfaces.hasMoreElements())
      {
         Enumeration<InetAddress> addresses = interfaces.nextElement().getInetAddresses();
         while (addresses.hasMoreElements())
         {
            InetAddress address = addresses.nextElement();
            if (address.getAddress().length == 4 && isInRange(address.getAddress(), networkBytes, maskBytes))
            {
               String ip = address.getHostAddress();
               if (!result.contains(ip))
               {
                  result.add(ip);
               }
            }
         }
      }
   }

   private static boolean isInRange(byte[] address, byte[] network, byte[] mask)
   {
      for (int i = 0; i < 4; i++)
      {
         if ((network[i] & mask[i]) != (address[i] & mask[i]))
         {
            return false;
         }
      }
      return true;
   }

   /**
    * Indicates whether SHM transport is available on Windows.
    * <p>
    * On Windows, SHM requires write access to {@code C:\ProgramData\eprosima\fastdds_interprocess}.
    * This is {@code true} only if running on Windows and the directory is writable.
    * On non-Windows platforms, this is always {@code false}.
    */
   public static final boolean SHM_TRANSPORT_AVAILABLE_ON_WINDOWS;

   static
   {
      if (System.getProperty("os.name").startsWith("Windows"))
      {
         File shmDir = new File("C:\\ProgramData\\eprosima\\fastdds_interprocess");

         if (!shmDir.exists())
         {
            shmDir.mkdirs();
         }

         SHM_TRANSPORT_AVAILABLE_ON_WINDOWS = Files.isDirectory(shmDir.toPath()) && Files.isWritable(shmDir.toPath());
      }
      else
      {
         SHM_TRANSPORT_AVAILABLE_ON_WINDOWS = false;
      }
   }
}
