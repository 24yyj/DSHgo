package com.dsh.remote;

import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Local port forwarder: the workbench hardcodes local service endpoints such
 * as ws://127.0.0.1:9230 (the inspector / file-resource channel). On the phone
 * that loopback address is the phone itself, so we listen on 127.0.0.1:9230
 * and tunnel each connection through the VPN to the PC's own 9230 service.
 * Raw TCP piping: WebSocket and HTTP both work untouched, and the page needs
 * no rewriting at all.
 */
public final class LocalForwarder {

    private static final String TAG = "DSHForwarder";
    private static final int LOCAL_PORT = 9230;

    private static ServerSocket server;
    private static Thread thread;
    private static volatile boolean running;
    private static String currentHost;
    private static int currentPort;
    private static boolean currentTls;
    private static String currentToken = "";
    private static final java.util.Set<Socket> sockets = new java.util.HashSet<>();

    /** Tailscale compatibility: TLS/SNI on 443 with no direct-mode cookie. */
    public static synchronized void start(final String targetHost) {
        start(targetHost, 443, true, "");
    }

    /**
     * @param targetHost PC host (tailnet DNS name, LAN IP or LAN hostname)
     * @param targetPort 443 for Tailscale Serve, or the bridge's direct port
     * @param tls        true for Tailscale Serve; false for campus/LAN HTTP
     * @param directToken pairing token required by the direct gate (may be empty)
     */
    public static synchronized void start(final String targetHost, final int targetPort,
                                          final boolean tls, final String directToken) {
        if (targetHost == null || targetHost.isEmpty() || targetPort <= 0 || targetPort > 65535) return;
        final String token = directToken == null ? "" : directToken;
        if (running && targetHost.equals(currentHost) && targetPort == currentPort
            && tls == currentTls && token.equals(currentToken)) return;
        stop();
        final ServerSocket listener;
        try {
            listener = new ServerSocket(LOCAL_PORT, 32, InetAddress.getByName("127.0.0.1"));
        } catch (Exception e) {
            Log.w(TAG, "listen failed: " + e.getMessage());
            return;
        }
        server = listener;
        currentHost = targetHost;
        currentPort = targetPort;
        currentTls = tls;
        currentToken = token;
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Log.i(TAG, "listening 127.0.0.1:" + LOCAL_PORT + " -> " + targetHost + ":" + targetPort
                        + (tls ? " (tls)" : ""));
                    while (!listener.isClosed()) {
                        final Socket client = listener.accept();
                        synchronized (LocalForwarder.class) {
                            if (server != listener) { closeQuietly(client); break; }
                            sockets.add(client);
                        }
                        new Thread(new Runnable() {
                            @Override public void run() {
                                pipe(client, targetHost, targetPort, tls, token);
                            }
                        }).start();
                    }
                } catch (Exception e) {
                    if (!listener.isClosed()) Log.w(TAG, "server failed: " + e.getMessage());
                } finally {
                    synchronized (LocalForwarder.class) {
                        // A previous listener must never tear down its replacement.
                        if (server == listener) stop();
                    }
                }
            }
        }, "dsh-local-forwarder");
        thread.setDaemon(true);
        thread.start();
    }

    public static synchronized void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {}
        server = null;
        currentHost = null;
        currentPort = 0;
        currentTls = false;
        currentToken = "";
        for (Socket socket : sockets) closeQuietly(socket);
        sockets.clear();
    }

    private static void pipe(Socket client, String targetHost, int targetPort, boolean tls, String directToken) {
        Socket upstream = null;
        try {
            client.setTcpNoDelay(true);
            client.setKeepAlive(true);
            client.setSoTimeout(15000);
            InetAddress ip = InetAddress.getByName(targetHost);
            // Tailscale mode connects through Serve on 443 (TLS+SNI). Direct
            // mode connects to the bridge's token-gated LAN port over plain
            // HTTP, because the campus network already reaches that port.
            Socket transport = new Socket();
            upstream = transport;
            synchronized (LocalForwarder.class) {
                if (!sockets.contains(client)) { closeQuietly(transport); return; }
                sockets.add(transport);
            }
            transport.connect(new java.net.InetSocketAddress(ip, targetPort), 20000);
            if (tls) {
                javax.net.ssl.SSLSocketFactory f = (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
                // Preserve the DNS peer identity even when connecting to a resolved
                // tailnet IP: both SNI and HTTPS endpoint verification need it.
                javax.net.ssl.SSLSocket ssl = (javax.net.ssl.SSLSocket) f.createSocket(transport, targetHost, targetPort, true);
                upstream = ssl;
                synchronized (LocalForwarder.class) {
                    sockets.remove(transport);
                    if (!sockets.contains(client)) { closeQuietly(ssl); return; }
                    sockets.add(ssl);
                }
                javax.net.ssl.SSLParameters sp = new javax.net.ssl.SSLParameters();
                sp.setEndpointIdentificationAlgorithm("HTTPS");
                sp.setServerNames(java.util.Collections.singletonList(new javax.net.ssl.SNIHostName(targetHost)));
                ssl.setSSLParameters(sp);
                ssl.setSoTimeout(15000);
                ssl.setTcpNoDelay(true);
                ssl.setKeepAlive(true);
                ssl.startHandshake();
            } else {
                transport.setSoTimeout(15000);
            }
            upstream.setTcpNoDelay(true);
            // The local service validates the handshake's Origin/Host (it only
            // trusts loopback), so rewrite those headers to 127.0.0.1 before
            // forwarding; everything after the header block flows raw.
            java.io.BufferedInputStream cin = new java.io.BufferedInputStream(client.getInputStream());
            java.io.ByteArrayOutputStream hs = new java.io.ByteArrayOutputStream();
            int b;
            while ((b = cin.read()) >= 0) {
                hs.write(b);
                if (hs.size() > 16384) throw new java.io.IOException("request headers too large");
                byte[] arr = hs.toByteArray();
                int n = arr.length;
                if (n >= 4 && arr[n - 1] == 10 && arr[n - 2] == 13 && arr[n - 3] == 10 && arr[n - 4] == 13) break;
            }
            String head = hs.toString("ISO-8859-1");
            if (!head.endsWith("\r\n\r\n")) throw new java.io.IOException("incomplete request headers");
            head = head.replaceAll("(?im)^Origin: .*$", "Origin: http://127.0.0.1:" + LOCAL_PORT);
            head = head.replaceAll("(?im)^Host: .*$", "Host: 127.0.0.1:" + LOCAL_PORT);
            if (directToken != null && !directToken.isEmpty()) {
                head = withDirectCookie(head, directToken);
            }
            // route through the bridge's /__insp endpoint (it reaches the PC's
            // loopback-only inspector): prefix the request path
            head = head.replaceFirst("^(GET|POST|PUT|HEAD) /", "$1 /__insp/");
            java.io.OutputStream uout = upstream.getOutputStream();
            uout.write(head.getBytes("ISO-8859-1"));
            uout.flush();
            client.setSoTimeout(0);
            upstream.setSoTimeout(0);
            pump(cin, uout, client, upstream);
            pump(upstream.getInputStream(), client.getOutputStream(), client, upstream);
        } catch (Exception e) {
            closePair(client, upstream);
        }
    }

    /** The bridge's direct listener requires its pairing cookie for /__insp too. */
    private static String withDirectCookie(String head, String token) {
        final String marker = "\r\n\r\n";
        if (!head.endsWith(marker)) return head;
        String block = head.substring(0, head.length() - marker.length());
        String cookie = "dshgo_direct=" + token;
        String[] lines = block.split("\r\n", -1);
        StringBuilder out = new StringBuilder();
        boolean added = false;
        for (String line : lines) {
            if (!added && line.regionMatches(true, 0, "Cookie:", 0, 7)) {
                out.append(line).append("; ").append(cookie).append("\r\n");
                added = true;
            } else {
                out.append(line).append("\r\n");
            }
        }
        if (!added) out.append("Cookie: ").append(cookie).append("\r\n");
        out.append("\r\n");
        return out.toString();
    }

    private static void pump(final InputStream in, final OutputStream out,
            final Socket client, final Socket upstream) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                byte[] buf = new byte[16384];
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                } catch (Exception ignored) {
                } finally {
                    closePair(client, upstream);
                }
            }
        }, "dsh-forward-pump");
        t.setDaemon(true);
        t.start();
    }

    private static void closeQuietly(Socket s) {
        try {
            if (s != null) s.close();
        } catch (Exception ignored) {}
    }

    private static synchronized void closePair(Socket client, Socket upstream) {
        closeQuietly(client);
        closeQuietly(upstream);
        sockets.remove(client);
        sockets.remove(upstream);
    }
}
