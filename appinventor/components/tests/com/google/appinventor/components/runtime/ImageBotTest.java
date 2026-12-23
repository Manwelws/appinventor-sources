// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.Base64;
import android.widget.ImageView;

import com.google.appinventor.components.runtime.imagebot.ImageBotToken;
import com.google.appinventor.components.runtime.shadows.ShadowEventDispatcher;
import com.google.appinventor.components.runtime.util.Base58Util;
import com.google.appinventor.components.runtime.util.IOUtils;

import com.google.protobuf.ByteString;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests for {@link ImageBot} covering proxy error reporting, direct OpenAI/Gemini APIs,
 * and Image component input handling.
 */
public class ImageBotTest extends RobolectricTestBase {
  private ImageBot imageBot;
  private HttpServer server;
  private String baseUrl;
  private final List<JSONObject> recordedBodies = new ArrayList<>();
  private final List<String> recordedPaths = new ArrayList<>();
  private final AtomicReference<String> lastMultipartBody = new AtomicReference<>();
  private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
  private final AtomicReference<String> lastGeminiKeyHeader = new AtomicReference<>();

  private byte[] tinyPngBytes;
  private String tinyPngBase64;

  @Before
  @Override
  public void setUp() {
    super.setUp();
    imageBot = new ImageBot(getForm());
    recordedBodies.clear();
    recordedPaths.clear();
    lastMultipartBody.set(null);
    lastAuthHeader.set(null);
    lastGeminiKeyHeader.set(null);

    Bitmap bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
    tinyPngBytes = out.toByteArray();
    tinyPngBase64 = Base64.encodeToString(tinyPngBytes, Base64.NO_WRAP);

    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      registerEndpoints();
      server.start();
      baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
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

  private void registerEndpoints() {
    server.createContext("/proxy/image/ok", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        ImageBotToken.response resp = ImageBotToken.response.newBuilder()
            .setImage(ByteString.copyFrom(tinyPngBytes))
            .build();
        byte[] bytes = resp.toByteArray();
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(bytes);
        }
      }
    });

    server.createContext("/proxy/image/err", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        byte[] bytes = "Over quota".getBytes("UTF-8");
        exchange.sendResponseHeaders(429, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(bytes);
        }
      }
    });

    server.createContext("/v1/images/generations", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String body = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        try {
          recordedBodies.add(new JSONObject(body));
        } catch (Exception ignored) {
          // ignored
        }
        String resp = "{\"data\":[{\"b64_json\":\"" + tinyPngBase64 + "\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1/images/edits", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String body = new String(IOUtils.readStream(exchange.getRequestBody()), "ISO-8859-1");
        lastMultipartBody.set(body);
        String resp = "{\"data\":[{\"b64_json\":\"" + tinyPngBase64 + "\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1beta/models", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastGeminiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String body = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        try {
          recordedBodies.add(new JSONObject(body));
        } catch (Exception ignored) {
          // ignored
        }
        String resp = "{\"candidates\":[{\"content\":{\"parts\":["
            + "{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\""
            + tinyPngBase64 + "\"}}]}}]}";
        sendJson(exchange, 200, resp);
      }
    });
  }

  private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
    byte[] bytes = json.getBytes("UTF-8");
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream os = exchange.getResponseBody()) {
      os.write(bytes);
    }
  }

  @Test
  public void testDefaultsAndNewProperties() {
    assertTrue(imageBot.UseProxy());
    assertEquals("DEFAULT", imageBot.ServiceURL());
    assertEquals("openai", imageBot.Provider());
    assertEquals("", imageBot.Model());
    assertEquals(256, imageBot.Size());
    assertEquals("", imageBot.ApiKey());
    imageBot.ApiKey("my-key");
    assertEquals("my-key", imageBot.ApiKey());
    imageBot.ApiKey(null);
    assertEquals("", imageBot.ApiKey());
    imageBot.ServiceURL(" default ");
    assertEquals("DEFAULT", imageBot.ServiceURL());
  }

  @Test
  public void testProxyHttpErrorFiresErrorOccurred() {
    imageBot.UseProxy(true);
    imageBot.ServiceURL(baseUrl + "/proxy/image/err");
    ImageBotToken.token tok = ImageBotToken.token.newBuilder().setVersion(1).build();
    imageBot.Token(Base58Util.encode(tok.toByteArray()));

    imageBot.CreateImage("A mountain");
    runAllAsynchronousCommandsAndEvents();

    ShadowEventDispatcher.assertEventFired(imageBot, "ErrorOccurred", 429, "Over quota");
  }

  @Test
  public void testDirectOpenAiCreateImageDefaultGptImage1() throws Exception {
    imageBot.UseProxy(false);
    imageBot.Provider("openai");
    imageBot.ApiKey("sk-img");
    imageBot.Size(256);
    imageBot.ServiceURL(baseUrl + "/v1");

    imageBot.CreateImage("A futuristic city");
    runAllAsynchronousCommandsAndEvents();

    assertEquals("Bearer sk-img", lastAuthHeader.get());
    assertEquals("/v1/images/generations", recordedPaths.get(0));
    JSONObject req = recordedBodies.get(0);
    assertEquals("gpt-image-1", req.getString("model"));
    assertEquals("1024x1024", req.getString("size"));
    assertFalse(req.has("response_format"));
  }

  @Test
  public void testDirectOpenAiCreateImageDallE2KeepsSizeAndResponseFormat() throws Exception {
    imageBot.UseProxy(false);
    imageBot.Provider("openai");
    imageBot.Model("dall-e-2");
    imageBot.Size(256);
    imageBot.ServiceURL(baseUrl + "/v1");

    imageBot.CreateImage("A pixel tree");
    runAllAsynchronousCommandsAndEvents();

    JSONObject req = recordedBodies.get(0);
    assertEquals("dall-e-2", req.getString("model"));
    assertEquals("256x256", req.getString("size"));
    assertEquals("b64_json", req.getString("response_format"));
  }

  @Test
  public void testDirectOpenAiEditImageWithMaskFromImageComponents() {
    imageBot.UseProxy(false);
    imageBot.Provider("openai");
    imageBot.ApiKey("sk-img");
    imageBot.Size(16);
    imageBot.ServiceURL(baseUrl + "/v1");

    Image src = new Image(getForm());
    Image mask = new Image(getForm());
    Bitmap bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
    ((ImageView) src.getView()).setImageDrawable(
        new BitmapDrawable(getForm().getResources(), bmp));
    ((ImageView) mask.getView()).setImageDrawable(
        new BitmapDrawable(getForm().getResources(), bmp));

    imageBot.EditImageWithMask(src, mask, "Add a hat");
    runAllAsynchronousCommandsAndEvents();

    assertEquals("/v1/images/edits", recordedPaths.get(0));
    assertTrue(lastMultipartBody.get().contains("name=\"prompt\"\r\n\r\nAdd a hat"));
    assertTrue(lastMultipartBody.get().contains("name=\"image\"; filename=\"image.png\""));
    assertTrue(lastMultipartBody.get().contains("name=\"mask\"; filename=\"mask.png\""));
  }

  @Test
  public void testEditImageWithMaskInvalidSourceFiresError() {
    imageBot.EditImageWithMask(null, null, "Add clouds");
    runAllEvents();
    ShadowEventDispatcher.assertEventFired(imageBot, "ErrorOccurred", -1,
        "Unable to load source image");
  }

  @Test
  public void testDirectGeminiCreateImage() throws Exception {
    imageBot.UseProxy(false);
    imageBot.Provider("gemini");
    imageBot.ApiKey("gem-img-key");
    imageBot.ServiceURL(baseUrl + "/v1beta");

    imageBot.CreateImage("A glowing lantern");
    runAllAsynchronousCommandsAndEvents();

    assertEquals("gem-img-key", lastGeminiKeyHeader.get());
    assertEquals("/v1beta/models/gemini-2.5-flash-image:generateContent", recordedPaths.get(0));
    assertTrue(recordedBodies.get(0).getJSONObject("generationConfig")
        .has("responseModalities"));
  }

  @Test
  public void testInvalidSizeIsClampedToPositive() {
    imageBot.Size(0);
    assertEquals(1, imageBot.Size());
    imageBot.Size(-128);
    assertEquals(1, imageBot.Size());
  }
}
