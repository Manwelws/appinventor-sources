// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Tests for {@link HttpUtil} covering plain HTTP, headers, and error stream handling.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 23, manifest = "tests/AndroidManifest.xml")
public class HttpUtilTest {
  private HttpServer server;
  private String baseUrl;

  /**
   * Starts a local HTTP test server with mock endpoints.
   *
   * @throws IOException if binding the server fails
   */
  @Before
  public void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/ok-get", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        byte[] resp = ("auth=" + auth).getBytes("UTF-8");
        exchange.sendResponseHeaders(200, resp.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(resp);
        }
      }
    });
    server.createContext("/ok-post", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        byte[] body = IOUtils.readStream(exchange.getRequestBody());
        String ct = exchange.getRequestHeaders().getFirst("Content-Type");
        byte[] resp = (ct + ":" + new String(body, "UTF-8")).getBytes("UTF-8");
        exchange.sendResponseHeaders(200, resp.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(resp);
        }
      }
    });
    server.createContext("/err-429", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        byte[] resp = "{\"error\":{\"message\":\"Rate limit exceeded\"}}".getBytes("UTF-8");
        exchange.sendResponseHeaders(429, resp.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(resp);
        }
      }
    });
    server.createContext("/err-500-empty", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(500, -1);
        exchange.close();
      }
    });
    server.start();
    baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /**
   * Stops the local HTTP test server.
   */
  @After
  public void tearDown() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  public void testGetWithHttpAndHeaders() throws Exception {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<byte[]> body = new AtomicReference<>();
    final AtomicReference<String> error = new AtomicReference<>();
    Map<String, String> headers = new HashMap<>();
    headers.put("Authorization", "Bearer test-key");

    HttpUtil.get("HttpUtilTest", baseUrl + "/ok-get", headers, new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String err) {
        code.set(responseCode);
        body.set(content);
        error.set(err);
      }
    });

    assertEquals(200, code.get());
    assertNull(error.get());
    assertEquals("auth=Bearer test-key", new String(body.get(), "UTF-8"));
  }

  @Test
  public void testPostWithHttpAndHeaders() throws Exception {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<byte[]> body = new AtomicReference<>();
    final AtomicReference<String> error = new AtomicReference<>();
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");

    HttpUtil.post("HttpUtilTest", baseUrl + "/ok-post", "{\"hello\":1}".getBytes("UTF-8"),
        headers, new HttpUtil.HttpCallback() {
          @Override
          public void onResponse(int responseCode, byte[] content, String err) {
            code.set(responseCode);
            body.set(content);
            error.set(err);
          }
        });

    assertEquals(200, code.get());
    assertNull(error.get());
    assertEquals("application/json:{\"hello\":1}", new String(body.get(), "UTF-8"));
  }

  @Test
  public void testPostPreserves4xxStatusAndErrorBody() throws Exception {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<byte[]> body = new AtomicReference<>();
    final AtomicReference<String> error = new AtomicReference<>();

    HttpUtil.post("HttpUtilTest", baseUrl + "/err-429", "{}".getBytes("UTF-8"),
        new HttpUtil.HttpCallback() {
          @Override
          public void onResponse(int responseCode, byte[] content, String err) {
            code.set(responseCode);
            body.set(content);
            error.set(err);
          }
        });

    assertEquals(429, code.get());
    assertNull(body.get());
    assertNotNull(error.get());
    assertEquals("{\"error\":{\"message\":\"Rate limit exceeded\"}}", error.get());
  }

  @Test
  public void testGetHandlesEmptyErrorStreamSafely() {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<String> error = new AtomicReference<>();

    HttpUtil.get("HttpUtilTest", baseUrl + "/err-500-empty", new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String err) {
        code.set(responseCode);
        error.set(err);
      }
    });

    assertEquals(500, code.get());
    assertNotNull(error.get());
  }

  @Test
  public void testNonHttpUrlSchemeReportsErrorInsteadOfCrashing() {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<String> error = new AtomicReference<>();

    HttpUtil.get("HttpUtilTest", "ftp://example.com/resource", new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String err) {
        code.set(responseCode);
        error.set(err);
      }
    });

    assertEquals(-1, code.get());
    assertNotNull(error.get());
    assertEquals("Unsupported URL scheme: ftp", error.get());
  }

  @Test
  public void testPostWithNullBodyDoesNotThrow() {
    final AtomicInteger code = new AtomicInteger();
    final AtomicReference<String> error = new AtomicReference<>();

    HttpUtil.post("HttpUtilTest", baseUrl + "/ok-post", null, new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String err) {
        code.set(responseCode);
        error.set(err);
      }
    });

    assertEquals(200, code.get());
    assertNull(error.get());
  }
}
