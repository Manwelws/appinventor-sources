// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime.util;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.view.View;
import android.widget.ImageView;

import com.google.appinventor.components.runtime.Canvas;
import com.google.appinventor.components.runtime.Form;
import com.google.appinventor.components.runtime.Image;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Shared utility helpers for direct REST generative AI requests in {@code ChatBot}
 * and {@code ImageBot}.
 */
public final class GenerativeAiUtil {
  public static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
  public static final String DEFAULT_OLLAMA_BASE_URL = "http://localhost:11434/v1";
  public static final String DEFAULT_GEMINI_BASE_URL =
      "https://generativelanguage.googleapis.com/v1beta";
  public static final String DEFAULT_ANTHROPIC_BASE_URL = "https://api.anthropic.com/v1";
  public static final String ANTHROPIC_API_VERSION = "2023-06-01";

  /**
   * Callback for decoded direct-API image responses.
   */
  public interface ImageDataCallback {
    void onImage(String revisedPrompt, byte[] imageBytes);

    void onError(int responseCode, String errorMessage);
  }

  private GenerativeAiUtil() {
  }

  /**
   * Normalizes a provider string to trimmed lowercase ASCII.
   *
   * @param rawProvider raw provider property value
   * @return normalized provider name, never null
   */
  public static String normalizeProvider(String rawProvider) {
    return rawProvider == null ? "" : rawProvider.trim().toLowerCase(Locale.US);
  }

  /**
   * Removes trailing forward slashes from a URL string.
   *
   * @param url input URL
   * @return trimmed URL without trailing slashes
   */
  public static String trimTrailingSlash(String url) {
    if (url == null) {
      return "";
    }
    String result = url.trim();
    while (result.endsWith("/")) {
      result = result.substring(0, result.length() - 1);
    }
    return result;
  }

  /**
   * Resolves an OpenAI-compatible endpoint URL given a suffix (such as
   * {@code "chat/completions"}, {@code "images/generations"}, {@code "images/edits"},
   * or {@code "models"}).
   *
   * @param serviceUrl current ServiceURL value
   * @param isDefault true if ServiceURL is set to the component default
   * @param suffix target path suffix without leading slash
   * @param defaultBaseUrl fallback base URL when {@code isDefault} is true
   * @return resolved endpoint URL
   */
  public static String resolveOpenAiEndpoint(String serviceUrl, boolean isDefault,
      String suffix, String defaultBaseUrl) {
    String base;
    if (isDefault) {
      base = trimTrailingSlash(defaultBaseUrl);
    } else {
      String custom = trimTrailingSlash(serviceUrl);
      String[] knownSuffixes = {
          "/chat/completions", "/images/generations", "/images/edits", "/models"
      };
      base = custom;
      for (String known : knownSuffixes) {
        if (custom.endsWith(known)) {
          if (known.equals("/" + suffix)) {
            return custom;
          }
          base = custom.substring(0, custom.length() - known.length());
          break;
        }
      }
    }
    return base + "/" + suffix;
  }

  /**
   * Resolves the base URL for Google Gemini REST endpoints.
   *
   * @param serviceUrl current ServiceURL value
   * @param isDefault true if ServiceURL is set to the component default
   * @return resolved Gemini API base URL without trailing slash
   */
  public static String resolveGeminiBaseUrl(String serviceUrl, boolean isDefault) {
    if (isDefault) {
      return DEFAULT_GEMINI_BASE_URL;
    }
    String custom = trimTrailingSlash(serviceUrl);
    int modelsIdx = custom.indexOf("/models/");
    if (modelsIdx != -1) {
      return custom.substring(0, modelsIdx);
    }
    return custom;
  }

  /**
   * Resolves the Google Gemini {@code :generateContent} endpoint URL for a model.
   *
   * @param serviceUrl current ServiceURL value
   * @param isDefault true if ServiceURL is set to the component default
   * @param activeModel Gemini model identifier
   * @return resolved generateContent URL
   */
  public static String resolveGeminiGenerateUrl(String serviceUrl, boolean isDefault,
      String activeModel) {
    if (!isDefault) {
      String custom = trimTrailingSlash(serviceUrl);
      if (custom.contains(":generateContent")) {
        return custom;
      }
    }
    return resolveGeminiBaseUrl(serviceUrl, isDefault)
        + "/models/" + activeModel + ":generateContent";
  }

  /**
   * Resolves an Anthropic REST endpoint URL ({@code "messages"} or {@code "models"}).
   *
   * @param serviceUrl current ServiceURL value
   * @param isDefault true if ServiceURL is set to the component default
   * @param suffix target path suffix without leading slash
   * @return resolved endpoint URL
   */
  public static String resolveAnthropicEndpoint(String serviceUrl, boolean isDefault,
      String suffix) {
    String base;
    if (isDefault) {
      base = DEFAULT_ANTHROPIC_BASE_URL;
    } else {
      String custom = trimTrailingSlash(serviceUrl);
      if (custom.endsWith("/messages")) {
        if (suffix.equals("messages")) {
          return custom;
        }
        base = custom.substring(0, custom.length() - "/messages".length());
      } else if (custom.endsWith("/models")) {
        if (suffix.equals("models")) {
          return custom;
        }
        base = custom.substring(0, custom.length() - "/models".length());
      } else {
        base = custom;
      }
    }
    return base + "/" + suffix;
  }

  /**
   * Builds headers for OpenAI / OpenAI-compatible HTTP requests.
   *
   * @param apiKey optional Bearer API key
   * @param contentType Content-Type header value
   * @return request headers map
   */
  public static Map<String, String> buildOpenAiHeaders(String apiKey, String contentType) {
    Map<String, String> headers = new HashMap<>();
    if (contentType != null && !contentType.isEmpty()) {
      headers.put("Content-Type", contentType);
    }
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("Authorization", "Bearer " + apiKey);
    }
    return headers;
  }

  /**
   * Builds headers for Google Gemini HTTP requests.
   *
   * @param apiKey optional Gemini API key
   * @return request headers map
   */
  public static Map<String, String> buildGeminiHeaders(String apiKey) {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("x-goog-api-key", apiKey);
    }
    return headers;
  }

  /**
   * Builds headers for Anthropic HTTP requests.
   *
   * @param apiKey optional Anthropic API key
   * @return request headers map
   */
  public static Map<String, String> buildAnthropicHeaders(String apiKey) {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", "application/json");
    headers.put("anthropic-version", ANTHROPIC_API_VERSION);
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("x-api-key", apiKey);
    }
    return headers;
  }

  /**
   * Loads a {@link Bitmap} from a {@link Canvas}, an {@link Image}, or a file/asset path.
   *
   * @param form active App Inventor form
   * @param source Canvas, Image component, or path string
   * @return loaded Bitmap, or null if unavailable
   * @throws IOException if loading from path fails
   */
  public static Bitmap loadBitmapFromSource(Form form, Object source) throws IOException {
    if (source instanceof Canvas) {
      return ((Canvas) source).getBitmap();
    } else if (source instanceof Image) {
      View view = ((Image) source).getView();
      Drawable drawable = (view instanceof ImageView)
          ? ((ImageView) view).getDrawable() : null;
      if (drawable == null && view != null) {
        drawable = view.getBackground();
      }
      if (drawable instanceof BitmapDrawable) {
        return ((BitmapDrawable) drawable).getBitmap();
      }
      return null;
    } else if (source != null) {
      BitmapDrawable drawable = MediaUtil.getBitmapDrawable(form, source.toString());
      return drawable != null ? drawable.getBitmap() : null;
    }
    return null;
  }

  /**
   * Scales a bitmap proportionally so neither dimension exceeds {@code maxDimension}.
   *
   * @param bitmap source bitmap
   * @param maxDimension maximum allowed width or height
   * @return original bitmap if already within bounds, or proportionally scaled bitmap
   */
  public static Bitmap scaleProportionally(Bitmap bitmap, int maxDimension) {
    if (bitmap == null || maxDimension <= 0) {
      return bitmap;
    }
    int width = bitmap.getWidth();
    int height = bitmap.getHeight();
    int maxDim = Math.max(width, height);
    if (maxDim <= maxDimension) {
      return bitmap;
    }
    float scale = (float) maxDimension / (float) maxDim;
    int scaledWidth = Math.max(1, Math.round(width * scale));
    int scaledHeight = Math.max(1, Math.round(height * scale));
    return Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true);
  }

  /**
   * Scales a bitmap to a square {@code size x size} bitmap.
   *
   * @param bitmap source bitmap
   * @param size target square dimension (clamped to at least 1)
   * @return square bitmap
   */
  public static Bitmap scaleToSquare(Bitmap bitmap, int size) {
    if (bitmap == null) {
      return null;
    }
    int target = Math.max(1, size);
    if (bitmap.getWidth() == target && bitmap.getHeight() == target) {
      return bitmap;
    }
    return Bitmap.createScaledBitmap(bitmap, target, target, false);
  }

  /**
   * Encodes a bitmap as PNG bytes.
   *
   * @param bitmap source bitmap
   * @return PNG byte array
   */
  public static byte[] bitmapToPngBytes(Bitmap bitmap) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer);
    return buffer.toByteArray();
  }

  /**
   * Encodes a bitmap as a single-line base64 PNG string.
   *
   * @param bitmap source bitmap
   * @return base64-encoded PNG string
   */
  public static String bitmapToBase64Png(Bitmap bitmap) {
    return Base64.encodeToString(bitmapToPngBytes(bitmap), Base64.NO_WRAP);
  }

  /**
   * Builds a Gemini {@code inlineData} JSON part containing a PNG bitmap.
   *
   * @param bitmap source bitmap
   * @return JSON object suitable for inclusion in Gemini {@code parts}
   * @throws JSONException if JSON construction fails
   */
  public static JSONObject buildGeminiInlineImagePart(Bitmap bitmap) throws JSONException {
    JSONObject inlineData = new JSONObject();
    inlineData.put("mimeType", "image/png");
    inlineData.put("data", bitmapToBase64Png(bitmap));
    return new JSONObject().put("inlineData", inlineData);
  }

  /**
   * Extracts inline image bytes from a Gemini {@code parts} JSON array, supporting both
   * camelCase ({@code inlineData}) and snake_case ({@code inline_data}) fields.
   *
   * @param parts Gemini candidate content parts array
   * @return decoded image bytes, or null if none present
   * @throws JSONException if JSON inspection fails
   */
  public static byte[] extractGeminiInlineImageBytes(JSONArray parts) throws JSONException {
    if (parts == null) {
      return null;
    }
    for (int i = 0; i < parts.length(); i++) {
      JSONObject part = parts.getJSONObject(i);
      JSONObject inlineData = part.optJSONObject("inlineData");
      if (inlineData == null) {
        inlineData = part.optJSONObject("inline_data");
      }
      if (inlineData != null && inlineData.has("data") && !inlineData.isNull("data")) {
        return Base64.decode(inlineData.getString("data"), Base64.DEFAULT);
      }
    }
    return null;
  }

  /**
   * Extracts text content from an OpenAI chat completion {@code message} object, handling
   * both string content and multimodal text-part arrays.
   *
   * @param messageObj OpenAI message JSON object
   * @return extracted text, never null
   */
  public static String extractOpenAiMessageText(JSONObject messageObj) {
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

  /**
   * Extracts a human-readable error message from a provider JSON error body if present.
   *
   * @param rawError raw error text returned by HTTP layer
   * @return extracted message or original raw error
   */
  public static String extractErrorMessage(String rawError) {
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

  /**
   * Normalizes an integer pixel size into an OpenAI-compatible {@code WxH} size string
   * appropriate for the selected model.
   *
   * @param activeModel OpenAI image model name
   * @param requestedSize requested image size in pixels
   * @return formatted {@code WxH} size string
   */
  public static String formatOpenAiImageSize(String activeModel, int requestedSize) {
    String lowerModel = activeModel == null ? "" : activeModel.toLowerCase(Locale.US);
    if (lowerModel.equals("dall-e-2")) {
      if (requestedSize == 256 || requestedSize == 512 || requestedSize == 1024) {
        return requestedSize + "x" + requestedSize;
      }
      return "512x512";
    }
    if (requestedSize <= 1024) {
      return "1024x1024";
    }
    return requestedSize + "x" + requestedSize;
  }

  /**
   * Parses an OpenAI image generation/edit JSON response, decoding {@code b64_json} or
   * downloading the returned {@code url}.
   *
   * @param logTag caller log tag
   * @param responseCode HTTP response code
   * @param content HTTP response bytes
   * @param error HTTP error string, if any
   * @param callback callback invoked with image bytes or error
   */
  public static void decodeOpenAiImageResponse(String logTag, int responseCode, byte[] content,
      String error, final ImageDataCallback callback) {
    if (error != null) {
      callback.onError(responseCode, extractErrorMessage(error));
      return;
    }
    try {
      JSONObject json = new JSONObject(new String(content, "UTF-8"));
      JSONArray data = json.getJSONArray("data");
      if (data.length() == 0) {
        callback.onImage("", null);
        return;
      }
      JSONObject item = data.getJSONObject(0);
      final String revisedPrompt = item.optString("revised_prompt", "");
      if (item.has("b64_json") && !item.isNull("b64_json")) {
        byte[] imageBytes = Base64.decode(item.getString("b64_json"), Base64.DEFAULT);
        callback.onImage(revisedPrompt, imageBytes);
      } else if (item.has("url") && !item.isNull("url")) {
        String imageUrl = item.getString("url");
        HttpUtil.get(logTag, imageUrl, new HttpUtil.HttpCallback() {
          @Override
          public void onResponse(int imgCode, byte[] imgBytes, String imgError) {
            if (imgError != null) {
              callback.onError(imgCode, imgError);
              return;
            }
            callback.onImage(revisedPrompt, imgBytes);
          }
        });
      } else {
        callback.onImage(revisedPrompt, null);
      }
    } catch (Exception e) {
      callback.onError(responseCode, e.toString());
    }
  }

  /**
   * Builds a {@code multipart/form-data} body for OpenAI {@code /images/edits}.
   *
   * @param boundary multipart boundary token
   * @param activeModel image model name
   * @param prompt edit prompt
   * @param sizeStr formatted {@code WxH} size string
   * @param includeResponseFormat true to include {@code response_format=b64_json}
   * @param sourcePng source PNG bytes
   * @param maskPng optional mask PNG bytes
   * @return encoded multipart payload
   * @throws IOException if writing to byte buffer fails
   */
  public static byte[] buildMultipartEditBody(String boundary, String activeModel,
      String prompt, String sizeStr, boolean includeResponseFormat,
      byte[] sourcePng, byte[] maskPng) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    writeMultipartField(out, boundary, "model", activeModel);
    writeMultipartField(out, boundary, "prompt", prompt);
    writeMultipartField(out, boundary, "size", sizeStr);
    if (includeResponseFormat) {
      writeMultipartField(out, boundary, "response_format", "b64_json");
    }
    writeMultipartFile(out, boundary, "image", "image.png", "image/png", sourcePng);
    if (maskPng != null) {
      writeMultipartFile(out, boundary, "mask", "mask.png", "image/png", maskPng);
    }
    out.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));
    return out.toByteArray();
  }

  private static void writeMultipartField(ByteArrayOutputStream out, String boundary,
      String name, String value) throws IOException {
    out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
    out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes("UTF-8"));
    out.write((value == null ? "" : value).getBytes("UTF-8"));
    out.write("\r\n".getBytes("UTF-8"));
  }

  private static void writeMultipartFile(ByteArrayOutputStream out, String boundary,
      String name, String fileName, String contentType, byte[] data) throws IOException {
    out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
    out.write(("Content-Disposition: form-data; name=\"" + name + "\"; filename=\""
        + fileName + "\"\r\n").getBytes("UTF-8"));
    out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes("UTF-8"));
    out.write(data);
    out.write("\r\n".getBytes("UTF-8"));
  }
}
