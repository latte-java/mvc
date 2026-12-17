/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;
import java.nio.file.Files;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.testng.Assert.*;

/**
 * Tests the URL that {@link Web#start()} logs for each listener: the scheme, the host taken from the certificate or the
 * bind address, and the port.
 */
public class StartupURLTest extends BaseWebTest {
  private static final Map<String, KeyStore.PrivateKeyEntry> CERTIFICATES = new HashMap<>();

  @DataProvider
  public static Object[][] listeners() {
    return new Object[][]{
        {"plain listener on all interfaces", (Callable<HTTPListenerConfiguration>) () -> new HTTPListenerConfiguration(PORT), "http://localhost:" + PORT},
        {"plain listener on an address with a host name", (Callable<HTTPListenerConfiguration>) () -> new HTTPListenerConfiguration(InetAddress.getByAddress("app.test", new byte[]{127, 0, 0, 1}), PORT), "http://app.test:" + PORT},
        {"plain listener on an address named by its IP literal", (Callable<HTTPListenerConfiguration>) () -> new HTTPListenerConfiguration(InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1}), PORT), "http://localhost:" + PORT},
        {"plain listener on the IPv6 loopback", (Callable<HTTPListenerConfiguration>) () -> new HTTPListenerConfiguration(InetAddress.getByName("::1"), PORT), "http://localhost:" + PORT},
        {"TLS listener with a DNS name after a wildcard and an IP", (Callable<HTTPListenerConfiguration>) () -> tlsListener(PORT, "dns:*.example.com,ip:127.0.0.1,dns:app.example.com"), "https://app.example.com:" + PORT},
        {"TLS listener with only a wildcard name", (Callable<HTTPListenerConfiguration>) () -> tlsListener(PORT, "dns:*.example.com"), "https://localhost:" + PORT},
        {"TLS listener without subject alternative names", (Callable<HTTPListenerConfiguration>) () -> tlsListener(PORT, null), "https://localhost:" + PORT}
    };
  }

  @DataProvider
  public static Object[][] nonLoopbackAddressTypes() {
    return new Object[][]{
        {Inet4Address.class, "http://{{address}}:" + PORT},
        {Inet6Address.class, "http://[{{address}}]:" + PORT}
    };
  }

  /**
   * Returns a certificate and key for the given subject alternative names, created with the JDK's keytool on first use.
   */
  private static synchronized KeyStore.PrivateKeyEntry certificate(String subjectAlternativeNames) throws Exception {
    String key = subjectAlternativeNames == null ? "" : subjectAlternativeNames;
    KeyStore.PrivateKeyEntry entry = CERTIFICATES.get(key);
    if (entry != null) {
      return entry;
    }

    Path dir = Files.createTempDirectory("startup-url-test");
    Path keystore = dir.resolve("keystore.p12");
    List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
        "-genkeypair", "-alias", "test", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=app.example.com",
        "-validity", "1", "-keystore", keystore.toString(), "-storetype", "PKCS12", "-storepass", "changeit"));
    if (subjectAlternativeNames != null) {
      command.addAll(List.of("-ext", "SAN=" + subjectAlternativeNames));
    }

    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(process.waitFor(), 0, "keytool failed: " + output);

    KeyStore store = KeyStore.getInstance("PKCS12");
    try (InputStream in = Files.newInputStream(keystore)) {
      store.load(in, "changeit".toCharArray());
    }

    entry = (KeyStore.PrivateKeyEntry) store.getEntry("test", new KeyStore.PasswordProtection("changeit".toCharArray()));
    Files.delete(keystore);
    Files.delete(dir);
    CERTIFICATES.put(key, entry);
    return entry;
  }

  private static int freePort() throws IOException {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  /**
   * Starts the Web and returns the messages it logged while starting.
   */
  private static List<String> startAndCaptureLog(Web web) {
    // Keep a strong reference to the logger so its handler isn't dropped with it
    Logger logger = Logger.getLogger(Web.class.getName());
    List<String> messages = new CopyOnWriteArrayList<>();
    Handler handler = new Handler() {
      @Override
      public void close() {
      }

      @Override
      public void flush() {
      }

      @Override
      public void publish(LogRecord record) {
        messages.add(new SimpleFormatter().formatMessage(record));
      }
    };

    logger.addHandler(handler);
    try {
      web.start();
    } finally {
      logger.removeHandler(handler);
    }

    return messages;
  }

  private static HTTPListenerConfiguration tlsListener(int port, String subjectAlternativeNames) throws Exception {
    KeyStore.PrivateKeyEntry entry = certificate(subjectAlternativeNames);
    return new HTTPListenerConfiguration(port, entry.getCertificate(), entry.getPrivateKey());
  }

  @Test(dataProvider = "listeners")
  public void logsListenerURL(String description, Callable<HTTPListenerConfiguration> listener, String expected)
      throws Exception {
    // Use case: Starting logs one URL for the listener, with the scheme from TLS, the first non-wildcard DNS name of
    // the certificate as the host, else a host for the bind address, and the port.
    try (var web = new Web().withListener(listener.call())) {
      assertEquals(startAndCaptureLog(web), List.of("Web application is available at [" + expected + "]"), description);
    }
  }

  @Test
  public void logsEveryListenerURL() throws Exception {
    // Use case: A Web with several listeners logs every listener's URL in one message, in the order they were added.
    int tlsPort = freePort();
    try (var web = new Web().withListener(new HTTPListenerConfiguration(PORT))
                            .withListener(tlsListener(tlsPort, "dns:app.example.com"))) {
      assertEquals(startAndCaptureLog(web),
          List.of("Web application is available at [http://localhost:" + PORT + ", https://app.example.com:" + tlsPort + "]"));
    }
  }

  @Test(dataProvider = "nonLoopbackAddressTypes")
  public void logsNonLoopbackBindAddress(Class<? extends InetAddress> type, String expected) throws Exception {
    // Use case: A listener bound to an address of a network interface is logged with that IP address as the host, in
    // brackets for IPv6. The test is skipped when the machine has no such address.
    InetAddress address = NetworkInterface.networkInterfaces()
                                          .filter(this::isUp)
                                          .flatMap(NetworkInterface::inetAddresses)
                                          .filter(type::isInstance)
                                          .filter(a -> !a.isLoopbackAddress())
                                          // Prefer an address without a scope, such as an IPv6 unique local address
                                          .min(Comparator.comparing(InetAddress::isLinkLocalAddress))
                                          .orElseThrow(() -> new SkipException("No non-loopback [" + type.getSimpleName() + "] address"));

    try (var web = new Web().withListener(new HTTPListenerConfiguration(address, PORT))) {
      assertEquals(startAndCaptureLog(web),
          List.of("Web application is available at [" + expected.replace("{{address}}", address.getHostAddress()) + "]"));
    }
  }

  private boolean isUp(NetworkInterface networkInterface) {
    try {
      return networkInterface.isUp();
    } catch (SocketException e) {
      return false;
    }
  }
}
