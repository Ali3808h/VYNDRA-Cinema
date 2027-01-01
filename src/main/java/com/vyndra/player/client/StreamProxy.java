package com.vyndra.player.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A tiny web server on this device only (127.0.0.1). FFmpeg reads plain http from it, and Java fetches the real
 * (https) file in ranged pieces. This makes live playback work with FFmpeg builds without https, and avoids the
 * slow / refused whole-file requests of YouTube's servers.
 */
final class StreamProxy {
    private static final long PIECE = 4L * 1024 * 1024;

    private record Source(String url, String agent) {}

    private static final Map<String, Source> sources = new ConcurrentHashMap<>();
    private static ServerSocket server;

    private StreamProxy() {}

    static synchronized String register(String url, String agent) throws IOException {
        if (server == null) {
            server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            Thread accept = new Thread(StreamProxy::accept, "vyndra-proxy");
            accept.setDaemon(true);
            accept.start();
        }
        if (sources.size() > 64) sources.clear();
        String token = UUID.randomUUID().toString().replace("-", "");
        sources.put(token, new Source(url, agent));
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + token;
    }

    private static void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                Thread t = new Thread(() -> serve(socket), "vyndra-proxy-stream");
                t.setDaemon(true);
                t.start();
            } catch (IOException closed) {
                return;
            }
        }
    }

    private static void serve(Socket socket) {
        try (socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
             OutputStream out = socket.getOutputStream()) {
            String request = in.readLine();
            if (request == null) return;
            long start = 0, end = -1;
            boolean ranged = false;
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (!lower.startsWith("range:")) continue;
                String value = lower.substring(lower.indexOf('=') + 1).trim();
                int dash = value.indexOf('-');
                if (dash <= 0) continue;
                start = Long.parseLong(value.substring(0, dash));
                if (dash + 1 < value.length()) end = Long.parseLong(value.substring(dash + 1));
                ranged = true;
            }
            String[] parts = request.split(" ");
            Source source = parts.length > 1 ? sources.get(parts[1].substring(1)) : null;
            if (source == null) {
                head(out, "404 Not Found", "Content-Length: 0\r\n");
                return;
            }
            relay(out, source, start, end, ranged);
        } catch (IOException | RuntimeException closed) {
            // FFmpeg closes the connection when it seeks or stops
        }
    }

    private static void relay(OutputStream out, Source source, long position, long end, boolean ranged) throws IOException {
        long total = -1;
        boolean started = false;
        int failures = 0;
        byte[] buffer = new byte[65536];
        while (total < 0 || position <= end) {
            HttpURLConnection c = null;
            try {
                long last = position + PIECE - 1;
                if (end >= 0) last = Math.min(last, end);
                c = (HttpURLConnection) URI.create(source.url()).toURL().openConnection();
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                if (source.agent() != null) c.setRequestProperty("User-Agent", source.agent());
                c.setRequestProperty("Range", "bytes=" + position + "-" + last);
                int code = c.getResponseCode();
                if (code == 416 && !started) {
                    head(out, "416 Range Not Satisfiable", "Content-Length: 0\r\n");
                    return;
                }
                if (code != 206 && code != 200) {
                    if (!started) {
                        head(out, "502 Bad Gateway", "Content-Length: 0\r\n");
                        return;
                    }
                    throw new IOException("HTTP " + code);
                }
                long skip = 0;
                if (code == 206) {
                    String range = c.getHeaderField("Content-Range"); // bytes a-b/total
                    total = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
                } else {
                    total = c.getContentLengthLong(); // the server ignored the range
                    skip = position;
                    if (total < 0) throw new IOException("unknown length");
                }
                if (end < 0 || end >= total) end = total - 1;
                if (!started) {
                    head(out, ranged ? "206 Partial Content" : "200 OK",
                            "Accept-Ranges: bytes\r\nContent-Type: video/mp4\r\nContent-Length: " + (end - position + 1) + "\r\n"
                                    + (ranged ? "Content-Range: bytes " + position + "-" + end + "/" + total + "\r\n" : ""));
                    started = true;
                }
                try (InputStream body = c.getInputStream()) {
                    body.skipNBytes(skip);
                    int n;
                    while (position <= end && (n = body.read(buffer, 0, (int) Math.min(buffer.length, end - position + 1))) > 0) {
                        try {
                            out.write(buffer, 0, n);
                        } catch (IOException playerClosed) {
                            return;
                        }
                        position += n;
                        failures = 0;
                    }
                }
                if (position <= end && ++failures > 3) return;
            } catch (IOException | RuntimeException upstream) {
                if (++failures > 3) return;
                try {
                    Thread.sleep(400L * failures);
                } catch (InterruptedException interrupted) {
                    return;
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    private static void head(OutputStream out, String status, String headers) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\n" + headers + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }
}
