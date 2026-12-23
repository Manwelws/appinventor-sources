// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.Base64;
import android.widget.ImageView;

import com.google.appinventor.components.runtime.chatbot.ChatBotToken;
import com.google.appinventor.components.runtime.shadows.ShadowEventDispatcher;
import com.google.appinventor.components.runtime.util.Base58Util;
import com.google.appinventor.components.runtime.util.IOUtils;
import com.google.appinventor.components.runtime.util.YailList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests for {@link ChatBot} covering proxy mode, direct REST API providers, and bugfixes.
 */
public class ChatBotTest extends RobolectricTestBase {
  private ChatBot chatBot;
  private HttpServer server;
  private String baseUrl;
  private final List<JSONObject> recordedBodies = new ArrayList<>();
  private final List<String> recordedPaths = new ArrayList<>();
  private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
  private final AtomicReference<String> lastGeminiKeyHeader = new AtomicReference<>();
  private final AtomicReference<String> lastAnthropicKeyHeader = new AtomicReference<>();

  private byte[] tinyPngBytes;
  private String tinyPngBase64;

  @Before
  @Override
  public void setUp() {
    super.setUp();
    chatBot = new ChatBot(getForm());
    recordedBodies.clear();
    recordedPaths.clear();
    lastAuthHeader.set(null);
    lastGeminiKeyHeader.set(null);
    lastAnthropicKeyHeader.set(null);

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
    server.createContext("/v1/chat/completions", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String bodyStr = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        try {
          recordedBodies.add(new JSONObject(bodyStr));
        } catch (Exception ignored) {
          // ignored
        }
        String resp = "{\"choices\":[{\"message\":{\"role\":\"assistant\","
            + "\"content\":\"Hello from OpenAI\"}}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1/images/generations", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String bodyStr = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        try {
          recordedBodies.add(new JSONObject(bodyStr));
        } catch (Exception ignored) {
          // ignored
        }
        String resp = "{\"data\":[{\"revised_prompt\":\"A nice cat\","
            + "\"b64_json\":\"" + tinyPngBase64 + "\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1/models", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        recordedPaths.add(exchange.getRequestURI().getPath());
        String resp = "{\"data\":[{\"id\":\"gpt-4o-mini\"},{\"id\":\"gpt-image-1\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1/messages", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastAnthropicKeyHeader.set(exchange.getRequestHeaders().getFirst("x-api-key"));
        recordedPaths.add(exchange.getRequestURI().getPath());
        String bodyStr = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        try {
          recordedBodies.add(new JSONObject(bodyStr));
        } catch (Exception ignored) {
          // ignored
        }
        String resp = "{\"content\":[{\"type\":\"text\",\"text\":\"Hello from Claude\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/v1beta/models", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        lastGeminiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
        String path = exchange.getRequestURI().getPath();
        recordedPaths.add(path);
        if (path.endsWith("/models")) {
          String resp = "{\"models\":[{\"name\":\"models/gemini-2.5-flash\"},"
              + "{\"name\":\"models/gemini-2.5-flash-image\"}]}";
          sendJson(exchange, 200, resp);
          return;
        }
        String bodyStr = new String(IOUtils.readStream(exchange.getRequestBody()), "UTF-8");
        boolean isImage = false;
        try {
          JSONObject req = new JSONObject(bodyStr);
          recordedBodies.add(req);
          JSONObject genCfg = req.optJSONObject("generationConfig");
          isImage = genCfg != null && genCfg.has("responseModalities");
        } catch (Exception ignored) {
          // ignored
        }
        if (isImage) {
          String resp = "{\"candidates\":[{\"content\":{\"parts\":["
              + "{\"text\":\"Generated image\"},"
              + "{\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\""
              + tinyPngBase64 + "\"}}]}}]}";
          sendJson(exchange, 200, resp);
        } else {
          String resp = "{\"candidates\":[{\"content\":{\"parts\":["
              + "{\"text\":\"internal thought\",\"thought\":true},"
              + "{\"text\":\"Hello from Gemini\"}]}}]}";
          sendJson(exchange, 200, resp);
        }
      }
    });

    server.createContext("/v1beta-empty/models", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        String resp = "{\"candidates\":[{\"content\":{\"role\":\"model\"},"
            + "\"finishReason\":\"MAX_TOKENS\"}]}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/err/chat/completions", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        sendJson(exchange, 429,
            "{\"error\":{\"message\":\"Quota exceeded on direct API\"}}");
      }
    });

    server.createContext("/proxy/model_list/v1", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        String resp = "{\"provider\":[\"chatgpt\",\"gemini\"],"
            + "\"model\":{\"google:gemini\":\"\",\"chatgpt:gpt-4o-mini\":\"gpt-4o-mini\"}}";
        sendJson(exchange, 200, resp);
      }
    });

    server.createContext("/proxy/chat/v1", new HttpHandler() {
      @Override
      public void handle(HttpExchange exchange) throws IOException {
        byte[] reqBytes = IOUtils.readStream(exchange.getRequestBody());
        ChatBotToken.request req = ChatBotToken.request.parseFrom(reqBytes);
        ChatBotToken.response resp = ChatBotToken.response.newBuilder()
            .setUuid("proxy-uuid-1")
            .setAnswer("Proxy reply to: " + req.getQuestion())
            .build();
        byte[] outBytes = resp.toByteArray();
        exchange.sendResponseHeaders(200, outBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(outBytes);
        }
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
  public void testDefaultsAndNullSafetyAndServiceUrlSafety() {
    assertTrue(chatBot.UseProxy());
    assertEquals(0, chatBot.MaxTokens());
    assertEquals("DEFAULT", chatBot.ServiceURL());
    assertEquals("chatgpt", chatBot.Provider());
    assertEquals("", chatBot.Model());
    assertEquals("", chatBot.ApiKey());
    assertEquals("", chatBot.System());

    chatBot.ApiKey(null);
    chatBot.System(null);
    chatBot.Token(null);
    chatBot.Provider(null);
    chatBot.Model(null);
    assertEquals("", chatBot.ApiKey());
    assertEquals("", chatBot.System());
    assertEquals("", chatBot.Provider());
    assertEquals("", chatBot.Model());

    // Malformed URL should not throw an exception
    chatBot.ServiceURL("not a valid uri :::");
    assertEquals("not a valid uri :::", chatBot.ServiceURL());

    // Resetting to DEFAULT (case-insensitive) restores default URL
    chatBot.ServiceURL(" default ");
    assertEquals("DEFAULT", chatBot.ServiceURL());
  }

  @Test
  public void testDirectOpenAiMultiTurnAndReset() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("openai");
    chatBot.ApiKey("sk-test");
    chatBot.System("Be concise.");
    chatBot.MaxTokens(256);
    chatBot.ServiceURL(baseUrl + "/v1");

    chatBot.Converse("Hi");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from OpenAI");
    assertEquals("Bearer sk-test", lastAuthHeader.get());
    assertEquals(1, recordedBodies.size());
    assertEquals("gpt-4o-mini", recordedBodies.get(0).getString("model"));
    assertEquals(256, recordedBodies.get(0).getInt("max_completion_tokens"));
    assertEquals(2, recordedBodies.get(0).getJSONArray("messages").length());

    // Second turn should include conversation history
    chatBot.Converse("Follow up");
    runAllAsynchronousCommandsAndEvents();
    JSONArray secondMessages = recordedBodies.get(1).getJSONArray("messages");
    assertEquals(4, secondMessages.length());
    assertEquals("assistant", secondMessages.getJSONObject(2).getString("role"));
    assertEquals("Hello from OpenAI", secondMessages.getJSONObject(2).getString("content"));

    // Reset clears history
    chatBot.ResetConversation();
    chatBot.Converse("Fresh start");
    runAllAsynchronousCommandsAndEvents();
    assertEquals(2, recordedBodies.get(2).getJSONArray("messages").length());
  }

  @Test
  public void testDirectOpenAiConverseWithImageFromImageComponent() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("openai");
    chatBot.ApiKey("sk-test");
    chatBot.ServiceURL(baseUrl + "/v1/chat/completions");

    Image img = new Image(getForm());
    Bitmap wideBitmap = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888);
    ((ImageView) img.getView()).setImageDrawable(
        new BitmapDrawable(getForm().getResources(), wideBitmap));

    chatBot.ConverseWithImage("What is this?", img);
    runAllAsynchronousCommandsAndEvents();

    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from OpenAI");
    JSONArray msgs = recordedBodies.get(0).getJSONArray("messages");
    JSONArray parts = msgs.getJSONObject(0).getJSONArray("content");
    assertEquals("text", parts.getJSONObject(0).getString("type"));
    assertEquals("image_url", parts.getJSONObject(1).getString("type"));
    assertTrue(parts.getJSONObject(1).getJSONObject("image_url").getString("url")
        .startsWith("data:image/png;base64,"));
  }

  @Test
  public void testDirectOpenAiCreateImageAndModelsAndProviders() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("openai");
    chatBot.ApiKey("sk-test");
    chatBot.ServiceURL(baseUrl + "/v1/chat/completions");

    chatBot.CreateImage("A cat");
    runAllAsynchronousCommandsAndEvents();
    assertEquals("/v1/images/generations", recordedPaths.get(0));
    assertEquals("gpt-image-2", recordedBodies.get(0).getString("model"));
    assertFalse(recordedBodies.get(0).has("response_format"));

    ShadowEventDispatcher.clearEvents();
    chatBot.GetModels();
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotModels",
        YailList.makeList(Arrays.asList("gpt-4o-mini", "gpt-image-1")));

    ShadowEventDispatcher.clearEvents();
    chatBot.GetProviders();
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotProviders",
        YailList.makeList(Arrays.asList("openai", "gemini", "anthropic", "ollama")));
  }

  @Test
  public void testDirectGeminiConverseAndCreateImageAndModels() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("gemini");
    chatBot.ApiKey("gem-key");
    chatBot.System("Act helpful");
    chatBot.MaxTokens(512);
    chatBot.ServiceURL(baseUrl + "/v1beta");

    chatBot.Converse("Hello Gemini");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from Gemini");
    assertEquals("gem-key", lastGeminiKeyHeader.get());
    assertEquals("/v1beta/models/gemini-flash-lite-latest:generateContent", recordedPaths.get(0));
    assertEquals(512, recordedBodies.get(0).getJSONObject("generationConfig")
        .getInt("maxOutputTokens"));

    chatBot.CreateImage("A sunset");
    runAllAsynchronousCommandsAndEvents();
    assertEquals("/v1beta/models/gemini-3.1-flash-image:generateContent", recordedPaths.get(1));

    ShadowEventDispatcher.clearEvents();
    chatBot.GetModels();
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotModels",
        YailList.makeList(Arrays.asList("gemini-2.5-flash", "gemini-2.5-flash-image")));
  }

  @Test
  public void testDirectAnthropicConverseAndCreateImageError() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("anthropic");
    chatBot.ApiKey("ant-key");
    chatBot.System("System rules");
    chatBot.ServiceURL(baseUrl + "/v1");

    chatBot.Converse("Hello Claude");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from Claude");
    assertEquals("ant-key", lastAnthropicKeyHeader.get());
    assertEquals("claude-sonnet-4-6", recordedBodies.get(0).getString("model"));
    assertEquals("System rules", recordedBodies.get(0).getString("system"));

    ShadowEventDispatcher.clearEvents();
    chatBot.CreateImage("Draw a house");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "ErrorOccurred", -1,
        "Anthropic does not support image generation directly");
  }

  @Test
  public void testDirectApiErrorExtractsMessage() {
    chatBot.UseProxy(false);
    chatBot.Provider("openai");
    chatBot.ServiceURL(baseUrl + "/err/chat/completions");

    chatBot.Converse("Trigger error");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "ErrorOccurred", 429,
        "Quota exceeded on direct API");
  }

  @Test
  public void testProxyModeConverseAndModelListFiltersEmpty() {
    chatBot.UseProxy(true);
    chatBot.ServiceURL(baseUrl + "/proxy/chat/v1");
    ChatBotToken.token tok = ChatBotToken.token.newBuilder().setVersion(1).build();
    chatBot.Token(Base58Util.encode(tok.toByteArray()));

    chatBot.Converse("Hello proxy");
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Proxy reply to: Hello proxy");

    ShadowEventDispatcher.clearEvents();
    chatBot.GetModels();
    runAllAsynchronousCommandsAndEvents();
    ShadowEventDispatcher.assertEventFired(chatBot, "GotModels",
        YailList.makeList(Arrays.asList("gpt-4o-mini")));
    assertNotNull(chatBot.ServiceURL());
  }

  @Test
  public void testDirectOllamaDefaultsAndOptionalApiKey() throws Exception {
    chatBot.UseProxy(false);
    chatBot.Provider("ollama");
    chatBot.ApiKey("");
    chatBot.ServiceURL(baseUrl + "/v1/");

    chatBot.Converse("Hi local LLM");
    runAllAsynchronousCommandsAndEvents();

    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from OpenAI");
    assertEquals(null, lastAuthHeader.get());
    assertEquals("gemma3", recordedBodies.get(0).getString("model"));
  }

  @Test
  public void testDirectGeminiFullCustomGenerateContentUrl() {
    chatBot.UseProxy(false);
    chatBot.Provider("gemini");
    chatBot.ApiKey("gem-key");
    chatBot.ServiceURL(baseUrl + "/v1beta/models/custom-model:generateContent/");

    chatBot.Converse("Use exact endpoint");
    runAllAsynchronousCommandsAndEvents();

    ShadowEventDispatcher.assertEventFired(chatBot, "GotResponse", "Hello from Gemini");
    assertEquals("/v1beta/models/custom-model:generateContent", recordedPaths.get(0));
  }

  @Test
  public void testDirectGeminiEmptyMaxTokensReportsError() {
    chatBot.UseProxy(false);
    chatBot.Provider("gemini");
    chatBot.ApiKey("gem-key");
    chatBot.ServiceURL(baseUrl + "/v1beta-empty");

    chatBot.Converse("Exhaust tokens");
    runAllAsynchronousCommandsAndEvents();

    ShadowEventDispatcher.assertEventFired(chatBot, "ErrorOccurred", 200,
        "Model returned no text (finishReason: MAX_TOKENS)");
  }
}
