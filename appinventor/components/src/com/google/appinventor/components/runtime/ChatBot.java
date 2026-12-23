// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2023-2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

/*
 * Chat Bot Component, based on the Translator Component
 * @author jis@mit.edu (Jeffrey I. Schiller)
 *
 */

package com.google.appinventor.components.runtime;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;

import com.google.appinventor.common.version.AppInventorFeatures;

import com.google.appinventor.components.annotations.DesignerComponent;
import com.google.appinventor.components.annotations.DesignerProperty;
import com.google.appinventor.components.annotations.PropertyCategory;
import com.google.appinventor.components.annotations.Provider;
import com.google.appinventor.components.annotations.ProviderModel;
import com.google.appinventor.components.annotations.SimpleEvent;
import com.google.appinventor.components.annotations.SimpleFunction;
import com.google.appinventor.components.annotations.SimpleObject;
import com.google.appinventor.components.annotations.SimpleProperty;
import com.google.appinventor.components.annotations.UsesLibraries;
import com.google.appinventor.components.annotations.UsesPermissions;

import com.google.appinventor.components.common.ComponentCategory;
import com.google.appinventor.components.common.PropertyTypeConstants;
import com.google.appinventor.components.common.YaVersion;

import com.google.appinventor.components.runtime.chatbot.ChatBotToken;
import com.google.appinventor.components.runtime.errors.StopBlocksExecution;

import com.google.appinventor.components.runtime.util.AsynchUtil;
import com.google.appinventor.components.runtime.util.Base58Util;
import com.google.appinventor.components.runtime.util.ErrorMessages;
import com.google.appinventor.components.runtime.util.FileUtil;
import com.google.appinventor.components.runtime.util.HttpUtil;
import com.google.appinventor.components.runtime.util.MediaUtil;
import com.google.appinventor.components.runtime.util.YailList;

import com.google.protobuf.ByteString;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The ChatBot component is a non-visible component for chatting with an AI
 * chatbot. By default, it communicates with a proxy run by MIT that supports
 * multiple LLM providers. Set UseProxy to false to connect directly to OpenAI,
 * OpenAI-compatible endpoints, Google Gemini, Anthropic Claude, or Ollama using
 * your own API key and/or custom ServiceURL.
 *
 * @author jis@mit.edu (Jeffrey I. Schiller)
 */

@DesignerComponent(version = YaVersion.CHATBOT_COMPONENT_VERSION,
    description = "A Non-visible component for communicating with an AI chat "
        + "bot. By default, this component communicates with a proxy run by MIT "
        + "supporting multiple LLM providers. You can also set UseProxy to false "
        + "to connect directly to OpenAI, OpenAI-compatible endpoints, Google Gemini, "
        + "Anthropic Claude, or Ollama with your own API key and ServiceURL. "
        + "This component is considered experimental.",
    category = ComponentCategory.EXPERIMENTAL,
    nonVisible = true,
    iconName = "images/chatbot.png")
@UsesPermissions(permissionNames = "android.permission.INTERNET")
@UsesLibraries(libraries = "protobuf-java-3.0.0.jar")
@SimpleObject
public class ChatBot extends AndroidNonvisibleComponent {

  private static final String CHATBOT_SERVICE_URL = AppInventorFeatures.chatBotHost() + "chat/v1";
  private static final String CHATBOT_API_URL = AppInventorFeatures.chatBotHost() + "model_list/v1";
  private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
  private static final String DEFAULT_OLLAMA_BASE_URL = "http://localhost:11434/v1";
  private static final String DEFAULT_GEMINI_BASE_URL =
      "https://generativelanguage.googleapis.com/v1beta";
  private static final String DEFAULT_ANTHROPIC_BASE_URL = "https://api.anthropic.com/v1";
  private static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
  private static final String DEFAULT_OPENAI_IMAGE_MODEL = "gpt-image-1";
  private static final String DEFAULT_OLLAMA_MODEL = "gemma3";
  private static final String DEFAULT_GEMINI_MODEL = "gemini-2.5-flash";
  private static final String DEFAULT_GEMINI_IMAGE_MODEL = "gemini-2.5-flash-image";
  private static final String DEFAULT_ANTHROPIC_MODEL = "claude-sonnet-4-6";
  private static final int DEFAULT_ANTHROPIC_MAX_TOKENS = 4096;
  private static final String ANTHROPIC_API_VERSION = "2023-06-01";
  private static final int MAX_IMAGE_DIMENSION = 1024;
  private static final String LOG_TAG = "ChatBot";
  private static final boolean DEBUG = false;

  private String apiKey;        // User supplied API key
  private String model = "";    // Model to use, provider dependent
  private String provider = "chatgpt";      // The provider to use (default chatgpt)
  private String system = "";   // The "System" prompt for the conversation
  private String token = "";    // MIT Access Token, generated by MockChatBot
  private String uuid = "";     // The UUID for continuing proxy conversations
  private String serviceURL = CHATBOT_SERVICE_URL;    // The service URL to use
  private String apiURL = CHATBOT_API_URL;    // The API URL to fetch models & providers list
  private boolean useProxy = true;            // True for MIT protobuf proxy, false for direct REST
  private int maxTokens = 0;                  // 0 = provider default

  private final Object historyLock = new Object();
  private final List<ConversationTurn> conversationHistory = new ArrayList<>();
  private final AtomicLong conversationEpoch = new AtomicLong(0);

  private static final class ConversationTurn {
    final String role;
    final String text;

    ConversationTurn(String role, String text) {
      this.role = role;
      this.text = text;
    }
  }

  /**
   * Creates a new component.
   *
   * @param container  container, component will be placed in
   */
  public ChatBot(ComponentContainer container) {
    super(container.$form());
  }

  /**
   * Reset the current conversation so the ChatBot forgets previous turns.
   */
  @SimpleFunction(description = "Reset the current conversation, Chat bot will forget "
      + "any previous conversation when responding in the future.")
  public void ResetConversation() {
    conversationEpoch.incrementAndGet();
    this.uuid = "";
    synchronized (historyLock) {
      conversationHistory.clear();
    }
  }

  /**
   * Ask a question of the ChatBot.
   *
   * @param question the prompt or question to send
   */
  @SimpleFunction(description = "Ask a question of the Chat Bot. Successive calls will "
      + "remember information from earlier in the conversation. Use the \"ResetConversation\" "
      + "function to reset for a new conversation.")
  public void Converse(final String question) {
    AsynchUtil.runAsynchronously(new Runnable() {
      @Override
      public void run() {
        performRequest(uuid, question, null, false);
      }
    });
  }

  /**
   * Create an image from a text description.
   *
   * @param description the description of the image to generate
   */
  @SimpleFunction(description = "Create an Image from a text description. When using the MIT "
      + "proxy, Gemini is supported. When UseProxy is false, OpenAI and Gemini are supported. "
      + "Leave Model blank to use the provider's default image model.")
  public void CreateImage(final String description) {
    AsynchUtil.runAsynchronously(new Runnable() {
      @Override
      public void run() {
        performRequest(uuid, description, null, true);
      }
    });
  }

  @SimpleFunction(description = "Get the list of available models.")
  public void GetModels() {
    AsynchUtil.runAsynchronously(new Runnable() {
      @Override
      public void run() {
        if (useProxy) {
          fetchList("models");
        } else {
          fetchDirectModels();
        }
      }
    });
  }

  @SimpleFunction(description = "Get the list of available providers.")
  public void GetProviders() {
    AsynchUtil.runAsynchronously(new Runnable() {
      @Override
      public void run() {
        if (useProxy) {
          fetchList("providers");
        } else {
          GotProviders(YailList.makeList(
              Arrays.asList("openai", "gemini", "anthropic", "ollama")));
        }
      }
    });
  }

  private void fetchList(final String type) {
    HttpUtil.get(LOG_TAG, apiURL, new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String error) {
        if (error != null) {
          ErrorOccurred(responseCode, error);
          return;
        }
        try {
          String response = new String(content, "UTF-8");
          JSONObject json = new JSONObject(response);

          if (type.equals("models")) {
            JSONObject modelObject = json.getJSONObject("model");
            List<String> models = new ArrayList<>();
            Iterator<String> keys = modelObject.keys();
            while (keys.hasNext()) {
              String value = modelObject.getString(keys.next());
              if (value != null && !value.isEmpty()) {
                models.add(value);
              }
            }
            GotModels(YailList.makeList(models));
          } else {
            JSONArray providerArray = json.getJSONArray("provider");
            List<String> providers = new ArrayList<>();
            for (int i = 0; i < providerArray.length(); i++) {
              providers.add(providerArray.getString(i));
            }
            GotProviders(YailList.makeList(providers));
          }
        } catch (Exception e) {
          Log.e(LOG_TAG, "Error parsing response from ChatBot", e);
          ErrorOccurred(responseCode, "Error parsing response from ChatBot");
        }
      }
    });
  }

  private void performRequest(String uuid, String question, Bitmap image, boolean doImage) {
    final long requestEpoch = conversationEpoch.get();
    if (!useProxy) {
      performDirectRequest(question, image, doImage, requestEpoch);
      return;
    }

    /* Convert Bitmap to an image ByteString suitable to send to the ChatBot proxy */
    ByteString imageString = null;
    if (image != null) {
      ByteArrayOutputStream imageBuffer = new ByteArrayOutputStream();
      image.compress(Bitmap.CompressFormat.PNG, 100, imageBuffer);
      imageString = ByteString.copyFrom(imageBuffer.toByteArray());
    }

    String iToken;
    int responseCode = -1;   // A reasonable default
    try {
      if (DEBUG) {
        Log.d(LOG_TAG, "performRequest: provider = " + provider);
      }
      if (!token.equals("") && token.substring(0, 1).equals("%")) {
        iToken = token.substring(1);
      } else {
        iToken = token;
      }
      byte[] decodedToken = Base58Util.decode(iToken);
      ChatBotToken.token token = ChatBotToken.token.parseFrom(decodedToken);
      ChatBotToken.request.Builder builder = ChatBotToken.request.newBuilder()
          .setToken(token)
          .setUuid(uuid)
          .setDoimage(doImage)
          .setProvider(provider)
          .setQuestion(question);
      if (!system.equals("") && uuid.equals("")) {
        builder = builder.setSystem(system);
      }
      if (apiKey != null && !apiKey.equals("")) {
        builder = builder.setApikey(apiKey);
      }
      if (!model.isEmpty()) {
        builder.setModel(model);
      }
      if (imageString != null) {
        builder.setInputimage(imageString);
      }
      ChatBotToken.request request = builder.build();

      HttpUtil.post(LOG_TAG, serviceURL, request.toByteArray(), new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, error);
            return;
          }
          try {
            ChatBotToken.response response = ChatBotToken.response.parseFrom(content);
            if (conversationEpoch.get() == requestEpoch) {
              ChatBot.this.uuid = response.getUuid();
            }
            parseResponse(response, doImage);
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing response from ChatBot", e);
            ErrorOccurred(responseCode, "Error parsing response from ChatBot");
          }
        }
      });
    } catch (Exception e) {
      ErrorOccurred(responseCode, "Error talking to ChatBot proxy");
    }
  }

  private void performDirectRequest(String question, Bitmap image, boolean doImage,
      long requestEpoch) {
    String normalizedProvider = normalizeProvider(provider);
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      performDirectGeminiRequest(question, image, doImage, requestEpoch);
    } else if (normalizedProvider.equals("anthropic") || normalizedProvider.equals("claude")) {
      if (doImage) {
        ErrorOccurred(-1, "Anthropic does not support image generation directly");
        return;
      }
      performDirectAnthropicRequest(question, image, requestEpoch);
    } else {
      if (doImage) {
        performDirectOpenAiImageRequest(question);
      } else {
        performDirectOpenAiChatRequest(question, image, normalizedProvider, requestEpoch);
      }
    }
  }

  private void performDirectOpenAiChatRequest(final String question, Bitmap image,
      String normalizedProvider, final long requestEpoch) {
    try {
      final String endpoint = resolveOpenAiEndpoint("chat/completions", normalizedProvider);
      final String activeModel = !model.isEmpty() ? model
          : (normalizedProvider.equals("ollama") ? DEFAULT_OLLAMA_MODEL : DEFAULT_OPENAI_MODEL);

      JSONArray messages = new JSONArray();
      if (system != null && !system.isEmpty()) {
        JSONObject sysMsg = new JSONObject();
        sysMsg.put("role", "system");
        sysMsg.put("content", system);
        messages.put(sysMsg);
      }

      List<ConversationTurn> historySnapshot = getHistorySnapshot();
      for (ConversationTurn turn : historySnapshot) {
        JSONObject msg = new JSONObject();
        msg.put("role", turn.role);
        msg.put("content", turn.text);
        messages.put(msg);
      }

      JSONObject userMsg = new JSONObject();
      userMsg.put("role", "user");
      if (image != null) {
        JSONArray parts = new JSONArray();
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", question);
        parts.put(textPart);

        JSONObject imageUrl = new JSONObject();
        imageUrl.put("url", "data:image/png;base64," + bitmapToBase64Png(image));
        JSONObject imagePart = new JSONObject();
        imagePart.put("type", "image_url");
        imagePart.put("image_url", imageUrl);
        parts.put(imagePart);
        userMsg.put("content", parts);
      } else {
        userMsg.put("content", question);
      }
      messages.put(userMsg);

      JSONObject payload = new JSONObject();
      payload.put("model", activeModel);
      payload.put("messages", messages);
      if (maxTokens > 0) {
        payload.put("max_completion_tokens", maxTokens);
      }

      Map<String, String> headers = buildOpenAiHeaders();
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, extractErrorMessage(error));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray choices = json.getJSONArray("choices");
            if (choices.length() == 0) {
              ErrorOccurred(responseCode, "Empty response from provider");
              return;
            }
            JSONObject messageObj = choices.getJSONObject(0).getJSONObject("message");
            String answer = extractOpenAiMessageText(messageObj);
            appendHistoryTurnIfCurrent(requestEpoch, question, answer);
            GotResponse(answer);
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing OpenAI response", e);
            ErrorOccurred(responseCode, "Error parsing response from ChatBot");
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Error building OpenAI request", e);
      ErrorOccurred(-1, "Error talking to ChatBot service: " + e.getMessage());
    }
  }

  private void performDirectOpenAiImageRequest(final String description) {
    try {
      String normalizedProvider = normalizeProvider(provider);
      final String endpoint = resolveOpenAiEndpoint("images/generations", normalizedProvider);
      String activeModel = !model.isEmpty() ? model : DEFAULT_OPENAI_IMAGE_MODEL;

      JSONObject payload = new JSONObject();
      payload.put("model", activeModel);
      payload.put("prompt", description);
      payload.put("n", 1);
      payload.put("size", "1024x1024");
      if (activeModel.toLowerCase(Locale.US).startsWith("dall-e")) {
        payload.put("response_format", "b64_json");
      }

      Map<String, String> headers = buildOpenAiHeaders();
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, extractErrorMessage(error));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray data = json.getJSONArray("data");
            if (data.length() == 0) {
              GotResponseWithImage("", "");
              return;
            }
            JSONObject item = data.getJSONObject(0);
            final String revisedPrompt = item.optString("revised_prompt", "");
            if (item.has("b64_json") && !item.isNull("b64_json")) {
              byte[] imageBytes = Base64.decode(item.getString("b64_json"), Base64.DEFAULT);
              saveChatBotImageAndNotify(revisedPrompt, imageBytes);
            } else if (item.has("url") && !item.isNull("url")) {
              String imageUrl = item.getString("url");
              HttpUtil.get(LOG_TAG, imageUrl, new HttpUtil.HttpCallback() {
                @Override
                public void onResponse(int imgCode, byte[] imgBytes, String imgError) {
                  if (imgError != null) {
                    ErrorOccurred(imgCode, imgError);
                    return;
                  }
                  saveChatBotImageAndNotify(revisedPrompt, imgBytes);
                }
              });
            } else {
              GotResponseWithImage(revisedPrompt, "");
            }
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing OpenAI image response", e);
            ErrorOccurred(responseCode, "Error parsing image response from ChatBot");
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Error building OpenAI image request", e);
      ErrorOccurred(-1, "Error talking to ChatBot service: " + e.getMessage());
    }
  }

  private void performDirectGeminiRequest(final String question, Bitmap image,
      final boolean doImage, final long requestEpoch) {
    try {
      String activeModel = !model.isEmpty() ? model
          : (doImage ? DEFAULT_GEMINI_IMAGE_MODEL : DEFAULT_GEMINI_MODEL);
      final String endpoint = resolveGeminiGenerateUrl(activeModel);

      JSONArray contents = new JSONArray();
      if (!doImage) {
        List<ConversationTurn> historySnapshot = getHistorySnapshot();
        for (ConversationTurn turn : historySnapshot) {
          JSONObject msg = new JSONObject();
          msg.put("role", turn.role.equals("assistant") ? "model" : "user");
          JSONArray parts = new JSONArray();
          parts.put(new JSONObject().put("text", turn.text));
          msg.put("parts", parts);
          contents.put(msg);
        }
      }

      JSONArray currentParts = new JSONArray();
      currentParts.put(new JSONObject().put("text", question));
      if (image != null) {
        JSONObject inlineData = new JSONObject();
        inlineData.put("mimeType", "image/png");
        inlineData.put("data", bitmapToBase64Png(image));
        currentParts.put(new JSONObject().put("inlineData", inlineData));
      }
      JSONObject currentTurn = new JSONObject();
      currentTurn.put("role", "user");
      currentTurn.put("parts", currentParts);
      contents.put(currentTurn);

      JSONObject payload = new JSONObject();
      payload.put("contents", contents);

      if (system != null && !system.isEmpty() && !doImage) {
        JSONObject sysInstruction = new JSONObject();
        JSONArray sysParts = new JSONArray();
        sysParts.put(new JSONObject().put("text", system));
        sysInstruction.put("parts", sysParts);
        payload.put("systemInstruction", sysInstruction);
      }

      JSONObject generationConfig = new JSONObject();
      boolean hasGenConfig = false;
      if (maxTokens > 0) {
        generationConfig.put("maxOutputTokens", maxTokens);
        hasGenConfig = true;
      }
      if (doImage) {
        JSONArray modalities = new JSONArray();
        modalities.put("TEXT");
        modalities.put("IMAGE");
        generationConfig.put("responseModalities", modalities);
        hasGenConfig = true;
      }
      if (hasGenConfig) {
        payload.put("generationConfig", generationConfig);
      }

      Map<String, String> headers = buildGeminiHeaders();
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, extractErrorMessage(error));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray candidates = json.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
              ErrorOccurred(responseCode, "Empty response from Gemini");
              return;
            }
            JSONObject candidate = candidates.getJSONObject(0);
            JSONObject contentObj = candidate.optJSONObject("content");
            JSONArray parts = contentObj != null ? contentObj.optJSONArray("parts") : null;
            StringBuilder textBuilder = new StringBuilder();
            byte[] imageBytes = null;
            if (parts != null) {
              for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                if (part.has("text") && !part.isNull("text")) {
                  textBuilder.append(part.getString("text"));
                }
                JSONObject inlineData = part.optJSONObject("inlineData");
                if (inlineData == null) {
                  inlineData = part.optJSONObject("inline_data");
                }
                if (inlineData != null && inlineData.has("data")) {
                  imageBytes = Base64.decode(inlineData.getString("data"), Base64.DEFAULT);
                }
              }
            }
            String answer = textBuilder.toString();
            if (imageBytes != null && imageBytes.length > 0) {
              saveChatBotImageAndNotify(answer, imageBytes);
            } else if (doImage) {
              GotResponseWithImage(answer, "");
            } else {
              appendHistoryTurnIfCurrent(requestEpoch, question, answer);
              GotResponse(answer);
            }
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing Gemini response", e);
            ErrorOccurred(responseCode, "Error parsing response from ChatBot");
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Error building Gemini request", e);
      ErrorOccurred(-1, "Error talking to ChatBot service: " + e.getMessage());
    }
  }

  private void performDirectAnthropicRequest(final String question, Bitmap image,
      final long requestEpoch) {
    try {
      final String endpoint = resolveAnthropicEndpoint("messages");
      final String activeModel = !model.isEmpty() ? model : DEFAULT_ANTHROPIC_MODEL;

      JSONArray messages = new JSONArray();
      List<ConversationTurn> historySnapshot = getHistorySnapshot();
      for (ConversationTurn turn : historySnapshot) {
        JSONObject msg = new JSONObject();
        msg.put("role", turn.role);
        msg.put("content", turn.text);
        messages.put(msg);
      }

      JSONObject userMsg = new JSONObject();
      userMsg.put("role", "user");
      if (image != null) {
        final JSONArray parts = new JSONArray();
        JSONObject sourceObj = new JSONObject();
        sourceObj.put("type", "base64");
        sourceObj.put("media_type", "image/png");
        sourceObj.put("data", bitmapToBase64Png(image));
        JSONObject imagePart = new JSONObject();
        imagePart.put("type", "image");
        imagePart.put("source", sourceObj);
        parts.put(imagePart);

        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", question);
        parts.put(textPart);
        userMsg.put("content", parts);
      } else {
        userMsg.put("content", question);
      }
      messages.put(userMsg);

      JSONObject payload = new JSONObject();
      payload.put("model", activeModel);
      payload.put("max_tokens", maxTokens > 0 ? maxTokens : DEFAULT_ANTHROPIC_MAX_TOKENS);
      if (system != null && !system.isEmpty()) {
        payload.put("system", system);
      }
      payload.put("messages", messages);

      Map<String, String> headers = buildAnthropicHeaders();
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, extractErrorMessage(error));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray contentArray = json.optJSONArray("content");
            StringBuilder textBuilder = new StringBuilder();
            if (contentArray != null) {
              for (int i = 0; i < contentArray.length(); i++) {
                JSONObject block = contentArray.getJSONObject(i);
                if ("text".equals(block.optString("type")) && block.has("text")) {
                  textBuilder.append(block.getString("text"));
                }
              }
            }
            String answer = textBuilder.toString();
            appendHistoryTurnIfCurrent(requestEpoch, question, answer);
            GotResponse(answer);
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing Anthropic response", e);
            ErrorOccurred(responseCode, "Error parsing response from ChatBot");
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Error building Anthropic request", e);
      ErrorOccurred(-1, "Error talking to ChatBot service: " + e.getMessage());
    }
  }

  private void fetchDirectModels() {
    final String normalizedProvider = normalizeProvider(provider);
    String url;
    Map<String, String> headers;
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      url = resolveGeminiBaseUrl() + "/models";
      headers = buildGeminiHeaders();
    } else if (normalizedProvider.equals("anthropic") || normalizedProvider.equals("claude")) {
      url = resolveAnthropicEndpoint("models");
      headers = buildAnthropicHeaders();
    } else {
      url = resolveOpenAiEndpoint("models", normalizedProvider);
      headers = buildOpenAiHeaders();
    }

    HttpUtil.get(LOG_TAG, url, headers, new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String error) {
        if (error != null) {
          ErrorOccurred(responseCode, extractErrorMessage(error));
          return;
        }
        try {
          JSONObject json = new JSONObject(new String(content, "UTF-8"));
          List<String> models = new ArrayList<>();
          if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
            JSONArray arr = json.optJSONArray("models");
            if (arr != null) {
              for (int i = 0; i < arr.length(); i++) {
                String name = arr.getJSONObject(i).optString("name", "");
                if (name.startsWith("models/")) {
                  name = name.substring("models/".length());
                }
                if (!name.isEmpty()) {
                  models.add(name);
                }
              }
            }
          } else {
            JSONArray arr = json.optJSONArray("data");
            if (arr != null) {
              for (int i = 0; i < arr.length(); i++) {
                String id = arr.getJSONObject(i).optString("id", "");
                if (!id.isEmpty()) {
                  models.add(id);
                }
              }
            }
          }
          GotModels(YailList.makeList(models));
        } catch (Exception e) {
          Log.e(LOG_TAG, "Error parsing direct models list", e);
          ErrorOccurred(responseCode, "Error parsing models list from ChatBot");
        }
      }
    });
  }

  /**
   * Ask a question of the ChatBot with an accompanying image.
   *
   * @param question the prompt or question about the image
   * @param source a Canvas, Image component, or image file path
   */
  @SimpleFunction(description = "Ask a question of the Chat Bot using an Image. Successive calls "
      + "will remember information from earlier in the conversation. Use the "
      + "\"ResetConversation\" function to reset for a new conversation.")
  public void ConverseWithImage(final String question, final Object source) {
    try {
      final Bitmap bitmap = loadImage(source);
      if (bitmap != null) {
        AsynchUtil.runAsynchronously(new Runnable() {
          @Override
          public void run() {
            performRequest(uuid, question, bitmap, false);
          }
        });
      } else {
        form.androidUIHandler.postDelayed(new Runnable() {
          @Override
          public void run() {
            ErrorOccurred(-1, "Invalid input to ChatBot");
          }
        }, 0);
        throw new StopBlocksExecution();
      }
    } catch (IOException e) {
      Log.e(LOG_TAG, "Unable to read image", e);
      ErrorOccurred(-1, "Unable to read image: " + e.getMessage());
    }
  }

  /**
   * Event indicating that a request has finished and has returned data (output from ChatBot).
   *
   * @param responseText the response content from the server
   */
  @SimpleEvent(description = "Event fired when the Chat Bot answers a question.")
  public void GotResponse(final String responseText) {
    form.runOnUiThread(new Runnable() {
        @Override
        public void run() {
          EventDispatcher.dispatchEvent(ChatBot.this, "GotResponse", responseText);
        }
      });
  }

  /**
   * Event indicating that we have received a response from the chatbot which
   * includes an Image and possibly text to go with it.
   *
   * @param responseText Textural Response from model
   * @param fileName Uri of Image Response
   */
  @SimpleEvent(description = "Event fired when the Chat Bot answers a question, with an image.")
  public void GotResponseWithImage(final String responseText, final String fileName) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        EventDispatcher.dispatchEvent(ChatBot.this, "GotResponseWithImage", responseText, fileName);
      }
    });
  }

  @SimpleEvent(description = "Event fired when models list is fetched.")
  public void GotModels(final YailList models) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        EventDispatcher.dispatchEvent(ChatBot.this, "GotModels", models);
      }
    });
  }

  @SimpleEvent(description = "Event fired when providers list is fetched.")
  public void GotProviders(final YailList providers) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        EventDispatcher.dispatchEvent(ChatBot.this, "GotProviders", providers);
      }
    });
  }

  /**
   * The "System" prompt value. Example: "You are a funny person."
   * It sets the tone or instructions for the conversation.
   */
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "The \"System\" prompt given to the AI model. It is "
          + "used to set the tone or instructions for a conversation. For example: "
          + "\"You are a funny person.\"",
      userVisible = true)
  public String System() {
    return system;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_TEXTAREA,
      defaultValue = "")
  @SimpleProperty(description = "The \"System\" prompt given to the AI model. It is "
      + "used to set the tone or instructions for a conversation. For example: "
      + "\"You are a funny person.\"",
      userVisible = true)
  public void System(String system) {
    this.system = system;
  }

  /**
   * The MIT Access token to use. MIT App Inventor will automatically fill this
   * value in. You should not need to change it. Not required when UseProxy is false.
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING,
      defaultValue = "")
  @SimpleProperty(description = "The MIT Access token to use when UseProxy is true. "
      + "MIT App Inventor will automatically fill this value in. You should not need "
      + "to change it.",
      userVisible = true, category = PropertyCategory.ADVANCED)
  public void Token(String token) {
    this.token = token;
  }

  /**
   * A provider API key supplied by the user. When UseProxy is true, if provided it
   * is forwarded instead of the key embedded in the proxy server. When UseProxy is
   * false, it is used directly to authenticate with the selected provider.
   * Consider storing your key using the Obfuscated Text block when packaging apps.
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING)
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "An API key for the AI provider. When UseProxy is true, if provided "
          + "it will be used instead of the proxy's built-in key. When UseProxy is false, "
          + "it is used directly with the provider API.")
  public void ApiKey(String apikey) {
    this.apiKey = apikey;
  }

  @SimpleProperty
  public String ApiKey() {
    return this.apiKey;
  }

  /**
   * Set the name of the provider to use. See https://appinv.us/chatbot for
   * the current list of supported proxy providers. When UseProxy is false,
   * supported providers include "openai", "gemini", "anthropic", and "ollama".
   */
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "Set the name of the provider to use. "
          + "See https://appinv.us/chatbot for supported MIT proxy providers, or use "
          + "\"openai\", \"gemini\", \"anthropic\", or \"ollama\" when UseProxy is false.",
      userVisible = true)
  public String Provider() {
    return provider;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_CHATBOT_PROVIDER,
      defaultValue = "chatgpt")
  @SimpleProperty(description = "Set the name of the provider to use. "
      + "See https://appinv.us/chatbot for supported MIT proxy providers, or use "
      + "\"openai\", \"gemini\", \"anthropic\", or \"ollama\" when UseProxy is false.",
      userVisible = true)
  public void Provider(@Provider String provider) {
    this.provider = provider == null ? "" : provider;
  }

  /**
   * Set the name of the model to use. Leaving this blank will result in the
   * default model set by the provider being used.
   */
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "Set the name of the model to use. "
          + "See https://appinv.us/chatbot for the current list of supported proxy "
          + "models, or specify any model supported by your direct provider when "
          + "UseProxy is false. Leaving this blank uses the provider's default model.",
      userVisible = true)
  public String Model() {
    return model;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_CHATBOT_MODEL,
      defaultValue = "")
  @SimpleProperty(description = "Set the name of the model to use. "
      + "See https://appinv.us/chatbot for the current list of supported proxy "
      + "models, or specify any model supported by your direct provider when "
      + "UseProxy is false. Leaving this blank uses the provider's default model.",
      userVisible = true)
  public void Model(@ProviderModel String model) {
    this.model = model == null ? "" : model;
  }

  /**
   * Get the ChatBot service URL currently in use.
   *
   * @return the service URL, or "DEFAULT" if using the default endpoint
   */
  @SimpleProperty
  public String ServiceURL() {
    if (serviceURL.equals(CHATBOT_SERVICE_URL)) {
      return "DEFAULT";
    } else {
      return serviceURL;
    }
  }

  /**
   * Set the ChatBot service URL. A setting of "DEFAULT" means that the
   * MIT server (when UseProxy is true) or the provider's default API endpoint
   * (when UseProxy is false) will be used.
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING,
      defaultValue = "DEFAULT")
  @SimpleProperty(description = "The ChatBot service URL to use. A setting of \"DEFAULT\" "
      + "means the MIT proxy server (when UseProxy is true) or the provider's default "
      + "REST API endpoint (when UseProxy is false) will be used.",
      category = PropertyCategory.ADVANCED)
  public void ServiceURL(String url) {
    if (url == null || url.trim().isEmpty() || url.trim().equals("DEFAULT")) {
      serviceURL = CHATBOT_SERVICE_URL;
      apiURL = CHATBOT_API_URL;
    } else {
      serviceURL = url.trim();
      try {
        apiURL = URI.create(serviceURL).resolve("../model_list/v1").toString();
      } catch (IllegalArgumentException e) {
        Log.w(LOG_TAG, "Invalid ServiceURL for model_list resolution: " + serviceURL, e);
        apiURL = CHATBOT_API_URL;
      }
    }
  }

  /**
   * Specifies whether to route requests through the MIT proxy server (true) or
   * connect directly to the AI provider's REST API (false).
   */
  @SimpleProperty(category = PropertyCategory.ADVANCED,
      description = "If true (default), requests are sent through the MIT ChatBot proxy "
          + "server. If false, requests are sent directly to the configured Provider's "
          + "REST API using your ApiKey and optional custom ServiceURL.")
  public boolean UseProxy() {
    return useProxy;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_BOOLEAN,
      defaultValue = "True")
  @SimpleProperty(description = "If true (default), requests are sent through the MIT ChatBot "
      + "proxy server. If false, requests are sent directly to the configured Provider's "
      + "REST API using your ApiKey and optional custom ServiceURL.",
      category = PropertyCategory.ADVANCED)
  public void UseProxy(boolean useProxy) {
    this.useProxy = useProxy;
  }

  /**
   * Maximum number of output tokens to request when UseProxy is false.
   * A value of 0 uses the provider's default limit.
   */
  @SimpleProperty(category = PropertyCategory.ADVANCED,
      description = "Maximum number of output tokens to generate when UseProxy is false. "
          + "Set to 0 to use the provider's default limit.")
  public int MaxTokens() {
    return maxTokens;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_NON_NEGATIVE_INTEGER,
      defaultValue = "0")
  @SimpleProperty(description = "Maximum number of output tokens to generate when UseProxy "
      + "is false. Set to 0 to use the provider's default limit.",
      category = PropertyCategory.ADVANCED)
  public void MaxTokens(int maxTokens) {
    this.maxTokens = Math.max(0, maxTokens);
  }

  /**
   * The ErrorOccurred event will be run when an error occurs during
   * processing, such as if you are over usage quota, or an error is
   * returned by the AI provider or proxy server.
   *
   * @param responseCode the HTTP status code returned by the server
   * @param responseText a description of the error
   */
  @SimpleEvent
  public void ErrorOccurred(final int responseCode, final String responseText) {
    form.runOnUiThread(new Runnable() {
        @Override
        public void run() {
          if (!EventDispatcher.dispatchEvent(ChatBot.this, "ErrorOccurred",
              responseCode, responseText)) {
            form.dispatchErrorOccurredEvent(ChatBot.this, "ErrorOccurred",
                ErrorMessages.ERROR_CHATBOT_ERROR, responseCode, responseText);
          }
        }
      });
  }

  private Bitmap loadImage(Object source) throws IOException {
    Bitmap bitmap = null;
    if (DEBUG) {
      Log.d(LOG_TAG, "loadImage source = " + source);
    }
    if (source instanceof Canvas) {
      bitmap = ((Canvas) source).getBitmap();
    } else if (source instanceof Image) {
      View view = ((Image) source).getView();
      Drawable drawable = (view instanceof ImageView)
          ? ((ImageView) view).getDrawable() : null;
      if (drawable == null) {
        drawable = view.getBackground();
      }
      if (drawable instanceof BitmapDrawable) {
        bitmap = ((BitmapDrawable) drawable).getBitmap();
      }
    } else if (source != null) {
      String sourceStr = source.toString();
      BitmapDrawable drawable = MediaUtil.getBitmapDrawable(form, sourceStr);
      if (drawable != null) {
        bitmap = drawable.getBitmap();
      }
    }
    if (bitmap != null) {
      int width = bitmap.getWidth();
      int height = bitmap.getHeight();
      int maxDim = Math.max(width, height);
      if (maxDim > MAX_IMAGE_DIMENSION) {
        float scale = (float) MAX_IMAGE_DIMENSION / (float) maxDim;
        int scaledWidth = Math.max(1, Math.round(width * scale));
        int scaledHeight = Math.max(1, Math.round(height * scale));
        bitmap = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true);
      }
    }
    return bitmap;
  }

  /*
   * Parse response from the Chatbot proxy. Extract the image data from the
   * returned protocol buffer, if provided. Call either GotResponse,
   * or GotResponseWithImage depending on whether or not an image was
   * returned.
   */
  private void parseResponse(ChatBotToken.response response, boolean doImage) {
    String responseText = response.getAnswer();
    byte[] responseImage = response.getOutputimage().toByteArray();
    if (DEBUG) {
      Log.d(LOG_TAG, "parseResponse: responseImage length = "
          + (responseImage == null ? 0 : responseImage.length));
    }
    if (responseImage != null && responseImage.length > 0) {
      saveChatBotImageAndNotify(responseText, responseImage);
    } else if (doImage) {
      // If we asked for an image, but didn't get one, still trigger
      // GotResponseWithImage with an empty string for the image.
      GotResponseWithImage(responseText, "");
    } else {
      GotResponse(responseText);
    }
  }

  private void saveChatBotImageAndNotify(String responseText, byte[] responseImage) {
    try {
      File outFile = FileUtil.getOutputFile("ChatBotImage");
      FileOutputStream out = new FileOutputStream(outFile);
      try {
        out.write(responseImage);
        out.flush();
      } finally {
        out.close();
      }
      String responseImageUri = Uri.fromFile(outFile).toString();
      GotResponseWithImage(responseText, responseImageUri);
    } catch (IOException e) {
      ErrorOccurred(ErrorMessages.ERROR_CANNOT_CREATE_FILE, "IO Error Writing Image File");
    }
  }

  private List<ConversationTurn> getHistorySnapshot() {
    synchronized (historyLock) {
      return new ArrayList<>(conversationHistory);
    }
  }

  private void appendHistoryTurnIfCurrent(long requestEpoch, String userText,
      String assistantText) {
    synchronized (historyLock) {
      if (conversationEpoch.get() == requestEpoch) {
        conversationHistory.add(new ConversationTurn("user", userText));
        conversationHistory.add(new ConversationTurn("assistant", assistantText));
      }
    }
  }

  private boolean isDefaultServiceUrl() {
    return serviceURL == null || serviceURL.isEmpty() || serviceURL.equals(CHATBOT_SERVICE_URL);
  }

  private static String normalizeProvider(String rawProvider) {
    return rawProvider == null ? "" : rawProvider.trim().toLowerCase(Locale.US);
  }

  private static String trimTrailingSlash(String url) {
    String result = url.trim();
    while (result.endsWith("/")) {
      result = result.substring(0, result.length() - 1);
    }
    return result;
  }

  private String resolveOpenAiEndpoint(String suffix, String normalizedProvider) {
    String base;
    if (isDefaultServiceUrl()) {
      base = normalizedProvider.equals("ollama")
          ? DEFAULT_OLLAMA_BASE_URL : DEFAULT_OPENAI_BASE_URL;
    } else {
      String custom = trimTrailingSlash(serviceURL);
      if (custom.endsWith("/chat/completions")) {
        if (suffix.equals("chat/completions")) {
          return custom;
        }
        base = custom.substring(0, custom.length() - "/chat/completions".length());
      } else if (custom.endsWith("/images/generations")) {
        if (suffix.equals("images/generations")) {
          return custom;
        }
        base = custom.substring(0, custom.length() - "/images/generations".length());
      } else {
        base = custom;
      }
    }
    return base + "/" + suffix;
  }

  private String resolveGeminiBaseUrl() {
    if (isDefaultServiceUrl()) {
      return DEFAULT_GEMINI_BASE_URL;
    }
    String custom = trimTrailingSlash(serviceURL);
    int modelsIdx = custom.indexOf("/models/");
    if (modelsIdx != -1) {
      return custom.substring(0, modelsIdx);
    }
    return custom;
  }

  private String resolveGeminiGenerateUrl(String activeModel) {
    if (!isDefaultServiceUrl()) {
      String custom = trimTrailingSlash(serviceURL);
      if (custom.contains(":generateContent")) {
        return custom;
      }
    }
    return resolveGeminiBaseUrl() + "/models/" + activeModel + ":generateContent";
  }

  private String resolveAnthropicEndpoint(String suffix) {
    String base;
    if (isDefaultServiceUrl()) {
      base = DEFAULT_ANTHROPIC_BASE_URL;
    } else {
      String custom = trimTrailingSlash(serviceURL);
      if (custom.endsWith("/messages")) {
        if (suffix.equals("messages")) {
          return custom;
        }
        base = custom.substring(0, custom.length() - "/messages".length());
      } else {
        base = custom;
      }
    }
    return base + "/" + suffix;
  }

  private Map<String, String> buildOpenAiHeaders() {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("Authorization", "Bearer " + apiKey);
    }
    return headers;
  }

  private Map<String, String> buildGeminiHeaders() {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("x-goog-api-key", apiKey);
    }
    return headers;
  }

  private Map<String, String> buildAnthropicHeaders() {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");
    headers.put("anthropic-version", ANTHROPIC_API_VERSION);
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("x-api-key", apiKey);
    }
    return headers;
  }

  private static String bitmapToBase64Png(Bitmap bitmap) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer);
    return Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP);
  }

  private static String extractOpenAiMessageText(JSONObject messageObj) throws JSONException {
    Object content = messageObj.opt("content");
    if (content instanceof String) {
      return (String) content;
    } else if (content instanceof JSONArray) {
      JSONArray arr = (JSONArray) content;
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < arr.length(); i++) {
        JSONObject part = arr.optJSONObject(i);
        if (part != null && part.has("text")) {
          sb.append(part.optString("text", ""));
        }
      }
      return sb.toString();
    }
    return "";
  }

  private static String extractErrorMessage(String rawError) {
    if (rawError == null || rawError.isEmpty()) {
      return "Unknown error";
    }
    try {
      JSONObject json = new JSONObject(rawError);
      JSONObject errObj = json.optJSONObject("error");
      if (errObj != null && errObj.has("message")) {
        return errObj.getString("message");
      }
      if (json.has("message")) {
        return json.getString("message");
      }
    } catch (JSONException ignored) {
      // Fall through to return raw error text
    }
    return rawError;
  }
}
