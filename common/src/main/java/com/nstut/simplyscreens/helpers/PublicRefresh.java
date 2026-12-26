package com.nstut.simplyscreens.helpers;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.*;

/** Small HTTP/1.0 subset for background refreshes. No proxy, redirect, cookies or ambient credentials. */
public final class PublicRefresh {
    public final byte[] body;
    public final String tag;
    private PublicRefresh(byte[] body, String tag) { this.body = body; this.tag = tag; }

    public static URI validate(String address) {
        URI uri = URI.create(address);
        if (address.length() > 1024 || !"https".equals(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null
                || uri.getPort() != -1 && uri.getPort() != 443) throw new IllegalArgumentException();
        return uri;
    }

    public static PublicRefresh get(String address, String tag, int limit) throws IOException {
        URI uri = validate(address);
        UrlSecurity.requirePublicHttpUrl(address);
        String host = uri.getHost();
        InetAddress target = InetAddress.getByName(host);
        if (UrlSecurity.isBlocked(target.getAddress()) || target.isSiteLocalAddress()
                || target.isAnyLocalAddress() || target.isMulticastAddress()) throw new IOException("Blocked address");
        long deadline = System.nanoTime() + 15000000000L;
        try (Socket raw = new Socket(Proxy.NO_PROXY)) {
            raw.connect(new InetSocketAddress(target, 443), 5000);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket tls = (SSLSocket)factory.createSocket(raw, host, 443, true)) {
                tls.setSoTimeout(5000);
                SSLParameters params = tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                tls.startHandshake();
                String path = URI.create(uri.toASCIIString()).getRawPath();
                String condition = tag.isEmpty() ? "" : "If-None-Match: " + tag + "\r\n";
                String request = "GET " + (path.isEmpty() ? "/" : path) + " HTTP/1.0\r\nHost: " + host
                        + "\r\nAccept: image/png,image/jpeg\r\n" + condition + "Connection: close\r\n\r\n";
                tls.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
                InputStream in = new BufferedInputStream(tls.getInputStream());
                StringBuilder header = new StringBuilder();
                while (header.length() < 16384 && System.nanoTime() < deadline) {
                    int b = in.read();
                    if (b < 0) throw new EOFException();
                    header.append((char)b);
                    int length = header.length();
                    if (b == 10 && length >= 4 && header.substring(length - 4).equals("\r\n\r\n")) break;
                }
                if (!header.toString().endsWith("\r\n\r\n")) throw new IOException("Bad header");
                String[] lines = header.toString().split("\r\n");
                if (lines[0].matches("HTTP/1[.][01] 304 .*") && !tag.isEmpty()) return new PublicRefresh(null, tag);
                if (!lines[0].matches("HTTP/1[.][01] 200 .*")) throw new IOException("Unexpected response");
                String next = "";
                int size = -1;
                for (String line : lines) {
                    if (line.regionMatches(true, 0, "ETag:", 0, 5) && line.matches("[ -~]{6,256}")) next = line.substring(5).trim();
                    if (line.regionMatches(true, 0, "Transfer-Encoding:", 0, 18)) throw new IOException("Unsupported encoding");
                    if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) size = Integer.parseInt(line.substring(15).trim());
                }
                if (size <= 0 || size > limit) throw new IOException("Missing or oversized body");
                byte[] data = new byte[size];
                for (int offset = 0; offset < size;) {
                    if (System.nanoTime() >= deadline) throw new SocketTimeoutException();
                    int n = in.read(data, offset, size - offset);
                    if (n < 0) throw new EOFException();
                    offset += n;
                }
                return new PublicRefresh(data, next);
            }
        }
    }
}
