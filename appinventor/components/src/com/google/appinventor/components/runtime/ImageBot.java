// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2023-2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime;

import android.graphics.Bitmap;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;

import com.google.appinventor.common.version.AppInventorFeatures;

import com.google.appinventor.components.annotations.DesignerComponent;
import com.google.appinventor.components.annotations.DesignerProperty;
import com.google.appinventor.components.annotations.PropertyCategory;
import com.google.appinventor.components.annotations.SimpleEvent;
import com.google.appinventor.components.annotations.SimpleFunction;
import com.google.appinventor.components.annotations.SimpleObject;
import com.google.appinventor.components.annotations.SimpleProperty;
import com.google.appinventor.components.annotations.UsesLibraries;
import com.google.appinventor.components.annotations.UsesPermissions;

import com.google.appinventor.components.common.ComponentCategory;
import com.google.appinventor.components.common.PropertyTypeConstants;
import com.google.appinventor.components.common.YaVersion;

import com.google.appinventor.components.runtime.errors.StopBlocksExecution;

import com.google.appinventor.components.runtime.imagebot.ImageBotToken;

import com.google.appinventor.components.runtime.util.AsynchUtil;
import com.google.appinventor.components.runtime.util.Base58Util;
import com.google.appinventor.components.runtime.util.ErrorMessages;
import com.google.appinventor.components.runtime.util.FileUtil;
import com.google.appinventor.components.runtime.util.HttpUtil;
import com.google.appinventor.components.runtime.util.MediaUtil;

import com.google.protobuf.ByteString;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The ImageBot is a non-visible component that creates and edits images using generative AI.
 * By default, it communicates with the MIT ImageBot proxy server. Set UseProxy to false to
 * connect directly to OpenAI (e.g., gpt-image-1, dall-e-3), OpenAI-compatible servers, or
 * Google Gemini (e.g., gemini-2.5-flash-image) with your own API key and optional ServiceURL.
 */
@SimpleObject
@DesignerComponent(
    version = YaVersion.IMAGEBOT_COMPONENT_VERSION,
    description = "A non-visible component that creates and edits images using generative AI. "
        + "By default it uses the MIT proxy server; set UseProxy to false to connect directly "
        + "to OpenAI, OpenAI-compatible endpoints, or Google Gemini with your own API key.",
    iconName = "images/paintpalette.png",
    nonVisible = true,
    category = ComponentCategory.EXPERIMENTAL,
    androidMinSdk = 9
)
@UsesPermissions(permissionNames = "android.permission.INTERNET")
@UsesLibraries(libraries = "protobuf-java-3.0.0.jar")
public class ImageBot extends AndroidNonvisibleComponent {
  public static final String LOG_TAG = ImageBot.class.getSimpleName();

  private static final boolean DEBUG = false;

  private static final String IMAGEBOT_SERVICE_URL = AppInventorFeatures.chatBotHost() + "image/v1";
  private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
  private static final String DEFAULT_GEMINI_BASE_URL =
      "https://generativelanguage.googleapis.com/v1beta";
  private static final String DEFAULT_OPENAI_IMAGE_MODEL = "gpt-image-1";
  private static final String DEFAULT_GEMINI_IMAGE_MODEL = "gemini-2.5-flash-image";

  private String apiKey = "";
  private boolean invert = true;
  private int size = 256;
  private String token;         // MIT Generated access token
  private String serviceUrl = IMAGEBOT_SERVICE_URL;
  private String provider = "openai";
  private String model = "";
  private boolean useProxy = true;

  public ImageBot(ComponentContainer container) {
    super(container.$form());
  }

  /**
   * The MIT Access token to use when UseProxy is true. MIT App Inventor will automatically
   * fill this value in. You should not need to change it.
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
   * Specifies the ApiKey used to authenticate with the ImageBot provider.
   *
   * @param apiKey the API key to use for requests
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING)
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "The API key used to authenticate with the image generation provider.")
  public void ApiKey(String apiKey) {
    this.apiKey = apiKey;
  }

  @SimpleProperty
  public String ApiKey() {
    return apiKey;
  }

  /**
   * Specifies whether the mask used for editing should have its alpha channel inverted.
   *
   * @param invert true if the alpha channel should be inverted, otherwise false
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_BOOLEAN,
      defaultValue = "True")
  @SimpleProperty(category = PropertyCategory.BEHAVIOR)
  public void InvertMask(boolean invert) {
    this.invert = invert;
  }

  @SimpleProperty
  public boolean InvertMask() {
    return invert;
  }

  /**
   * Specifies the size of the generated image (e.g., 256, 512, or 1024).
   * Note that modern models such as gpt-image-1 and dall-e-3 require at least 1024.
   *
   * @param size the desired image size
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_NON_NEGATIVE_INTEGER,
      defaultValue = "256")
  @SimpleProperty(category = PropertyCategory.BEHAVIOR)
  public void Size(int size) {
    this.size = Math.max(1, size);
  }

  @SimpleProperty
  public int Size() {
    return size;
  }

  /**
   * Get the ImageBot service URL currently in use.
   *
   * @return the service URL, or "DEFAULT" if using the default endpoint
   */
  @SimpleProperty
  public String ServiceURL() {
    if (serviceUrl.equals(IMAGEBOT_SERVICE_URL)) {
      return "DEFAULT";
    } else {
      return serviceUrl;
    }
  }

  /**
   * Set the ImageBot service URL. A setting of "DEFAULT" means that the MIT server
   * (when UseProxy is true) or the provider's default REST endpoint (when UseProxy is false)
   * will be used.
   */
  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING,
      defaultValue = "DEFAULT")
  @SimpleProperty(description = "The ImageBot service URL to use. A setting of \"DEFAULT\" "
      + "means the MIT proxy server (when UseProxy is true) or the provider's default "
      + "REST API endpoint (when UseProxy is false) will be used.",
      category = PropertyCategory.ADVANCED)
  public void ServiceURL(String url) {
    if (url == null || url.trim().isEmpty() || url.trim().equals("DEFAULT")) {
      serviceUrl = IMAGEBOT_SERVICE_URL;
    } else {
      serviceUrl = url.trim();
    }
  }

  /**
   * Specifies the image generation provider to use when UseProxy is false
   * (e.g., "openai" or "gemini").
   */
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "The image generation provider to use when UseProxy is false "
          + "(for example, \"openai\" or \"gemini\").")
  public String Provider() {
    return provider;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING,
      defaultValue = "openai")
  @SimpleProperty(description = "The image generation provider to use when UseProxy is false "
      + "(for example, \"openai\" or \"gemini\").",
      category = PropertyCategory.BEHAVIOR)
  public void Provider(String provider) {
    this.provider = provider == null ? "" : provider;
  }

  /**
   * Specifies the model name to use when UseProxy is false (for example,
   * "gpt-image-1", "dall-e-3", or "gemini-2.5-flash-image"). Leaving this blank
   * uses the provider's default model.
   */
  @SimpleProperty(category = PropertyCategory.BEHAVIOR,
      description = "The image model to use when UseProxy is false (for example, "
          + "\"gpt-image-1\", \"dall-e-3\", or \"gemini-2.5-flash-image\"). Leaving this "
          + "blank uses the provider's default model.")
  public String Model() {
    return model;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_STRING,
      defaultValue = "")
  @SimpleProperty(description = "The image model to use when UseProxy is false (for example, "
      + "\"gpt-image-1\", \"dall-e-3\", or \"gemini-2.5-flash-image\"). Leaving this "
      + "blank uses the provider's default model.",
      category = PropertyCategory.BEHAVIOR)
  public void Model(String model) {
    this.model = model == null ? "" : model;
  }

  /**
   * Specifies whether to route requests through the MIT proxy server (true) or
   * connect directly to the provider's REST API (false).
   */
  @SimpleProperty(category = PropertyCategory.ADVANCED,
      description = "If true (default), requests are sent through the MIT ImageBot proxy "
          + "server. If false, requests are sent directly to the configured Provider's "
          + "REST API using your ApiKey and optional custom ServiceURL.")
  public boolean UseProxy() {
    return useProxy;
  }

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_BOOLEAN,
      defaultValue = "True")
  @SimpleProperty(description = "If true (default), requests are sent through the MIT ImageBot "
      + "proxy server. If false, requests are sent directly to the configured Provider's "
      + "REST API using your ApiKey and optional custom ServiceURL.",
      category = PropertyCategory.ADVANCED)
  public void UseProxy(boolean useProxy) {
    this.useProxy = useProxy;
  }

  // region Methods

  /**
   * Create an image using the given description.
   *
   * @param description a description of the image to create
   */
  @SimpleFunction
  public void CreateImage(final String description) {
    AsynchUtil.runAsynchronously(new Runnable() {
      @Override
      public void run() {
        if (useProxy) {
          doCreateImage(description);
        } else {
          doDirectCreateImage(description);
        }
      }
    });
  }

  /**
   * Edit the source image using the given description. Editable areas of the image should have
   * a transparent alpha. The source can be a Canvas component, an Image component, or a string
   * representing the path to a file.
   *
   * @param source      the source image
   * @param description the description of how to edit the image
   */
  @SimpleFunction
  @Deprecated
  public void EditImage(Object source, final String description) {
    try {
      // Load the image on the main thread. This isn't ideal but prevents the image from being
      // edited after this method is called but before the image is copied.
      final Bitmap bitmap = loadImage(source);
      if (bitmap != null) {
        AsynchUtil.runAsynchronously(new Runnable() {
          @Override
          public void run() {
            if (useProxy) {
              doEditImage(bitmap, null, description);
            } else {
              doDirectEditImage(bitmap, null, description);
            }
          }
        });
      } else {
        form.androidUIHandler.postDelayed(new Runnable() {
          @Override
          public void run() {
            ErrorOccurred(-1, "Invalid input to EditImage");
          }
        }, 0);
        throw new StopBlocksExecution();
      }
    } catch (IOException e) {
      Log.e(LOG_TAG, "Unable to read source image", e);
      ErrorOccurred(-1, "Unable to read source image: " + e.getMessage());
    }
  }

  /**
   * Edit the imageSource using the given description. The editable area of the image should be
   * indicated by the maskSource. The sources can be a Canvas, an Image, or a string
   * representing the path to a file.
   *
   * @param imageSource the source image
   * @param maskSource  the edit mask for the image
   * @param prompt      the description of how to edit the image
   */
  @SimpleFunction
  public void EditImageWithMask(Object imageSource, Object maskSource, final String prompt) {
    try {
      final Bitmap bitmap = loadImage(imageSource);
      if (bitmap == null) {
        ErrorOccurred(-1, "Unable to load source image");
        return;
      }
      final Bitmap mask = loadMask(maskSource);
      if (mask == null) {
        ErrorOccurred(-1, "Unable to load mask image");
        return;
      }
      AsynchUtil.runAsynchronously(new Runnable() {
        @Override
        public void run() {
          if (useProxy) {
            doEditImage(bitmap, mask, prompt);
          } else {
            doDirectEditImage(bitmap, mask, prompt);
          }
        }
      });
    } catch (IOException e) {
      Log.e(LOG_TAG, "Unable to read source image", e);
      ErrorOccurred(-1, "Unable to read source image: " + e.getMessage());
    }
  }

  // endregion

  // region Events

  /**
   * The ImageCreated event will be run when the ImageBot successfully creates an image.
   *
   * @param fileName the location of the created PNG file
   */
  @SimpleEvent
  public void ImageCreated(String fileName) {
    EventDispatcher.dispatchEvent(this, "ImageCreated", fileName);
  }

  /**
   * The ImageEdited event will be run when the ImageBot successfully edits an image.
   *
   * @param fileName the location of the edited PNG file.
   */
  @SimpleEvent
  public void ImageEdited(String fileName) {
    EventDispatcher.dispatchEvent(this, "ImageEdited", fileName);
  }

  /**
   * The ErrorOccurred event will be run when an error occurs during processing, such as if you
   * forget to provide an API key or the server is overloaded.
   *
   * @param responseCode the HTTP status code returned by the server
   * @param responseText a description of the error
   */
  @SimpleEvent
  public void ErrorOccurred(int responseCode, String responseText) {
    if (!EventDispatcher.dispatchEvent(this, "ErrorOccurred", responseCode, responseText)) {
      form.dispatchErrorOccurredEvent(ImageBot.this, "ErrorOccurred",
          ErrorMessages.ERROR_IMAGEBOT_ERROR, responseCode, responseText);
    }
  }

  private static class ImageException extends Exception {
    private final int code;
    private final String description;

    private ImageException(int code, String description, Throwable cause) {
      super(cause);
      this.code = code;
      this.description = description;
    }

    private String getResponseMessage() {
      return description;
    }

    private int getResponseCode() {
      return code;
    }
  }

  // endregion

  private void doCreateImage(String prompt) {
    try {
      String iToken;
      if (token != null && !token.equals("") && token.charAt(0) == '%') {
        iToken = token.substring(1);
      } else {
        iToken = token;
      }
      byte[] decodedToken = Base58Util.decode(iToken);
      ImageBotToken.token token = ImageBotToken.token.parseFrom(decodedToken);
      ImageBotToken.request.Builder builder = ImageBotToken.request.newBuilder()
          .setToken(token)
          .setSize("" + size)
          .setOperation(ImageBotToken.request.OperationType.CREATE)
          .setPrompt(prompt);
      if (apiKey != null && !apiKey.isEmpty()) {
        builder = builder.setApikey(apiKey);
      }
      ImageBotToken.request request = builder.build();
      sendRequest(request, new Callback() {
        @Override
        public void onResult(final String fileName, final ImageException e) {
          notifyCreateResult(fileName, e);
        }
      });
    } catch (final Exception e) {
      Log.e(LOG_TAG, "Unable to create image", e);
      notifyError(404, e.toString());
    }
  }

  private void doEditImage(Bitmap source, Bitmap mask, String description) {
    ByteArrayOutputStream sourceBuffer = new ByteArrayOutputStream();
    source.compress(Bitmap.CompressFormat.PNG, 100, sourceBuffer);
    ByteString sourceString = ByteString.copyFrom(sourceBuffer.toByteArray());

    ByteString maskString = null;
    if (mask != null) {
      ByteArrayOutputStream maskBuffer = new ByteArrayOutputStream();
      mask.compress(Bitmap.CompressFormat.PNG, 100, maskBuffer);
      maskString = ByteString.copyFrom(maskBuffer.toByteArray());
    }

    String iToken;
    if (token != null && !token.equals("") && token.charAt(0) == '%') {
      iToken = token.substring(1);
    } else {
      iToken = token;
    }
    ImageBotToken.token token;
    try {
      byte[] decodedToken = Base58Util.decode(iToken);
      token = ImageBotToken.token.parseFrom(decodedToken);
    } catch (IOException e) {
      notifyError(403, "Invalid Token");
      return;
    }
    ImageBotToken.request.Builder builder = ImageBotToken.request.newBuilder()
        .setToken(token)
        .setSource(sourceString)
        .setOperation(ImageBotToken.request.OperationType.EDIT)
        .setSize("" + size)
        .setPrompt(description);
    if (apiKey != null && !apiKey.isEmpty()) {
      builder = builder.setApikey(apiKey);
    }
    if (maskString != null) {
      builder.setMask(maskString);
    }
    ImageBotToken.request request = builder.build();
    sendRequest(request, new Callback() {
      @Override
      public void onResult(final String fileName, final ImageException e) {
        notifyEditResult(fileName, e);
      }
    });
  }

  private void doDirectCreateImage(String prompt) {
    String normalizedProvider = normalizeProvider(provider);
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      doDirectGeminiImage(prompt, null, null, false);
    } else {
      doDirectOpenAiCreateImage(prompt);
    }
  }

  private void doDirectEditImage(Bitmap source, Bitmap mask, String description) {
    String normalizedProvider = normalizeProvider(provider);
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      doDirectGeminiImage(description, source, mask, true);
    } else {
      doDirectOpenAiEditImage(source, mask, description);
    }
  }

  private void doDirectOpenAiCreateImage(String prompt) {
    try {
      final String endpoint = resolveOpenAiEndpoint("images/generations");
      String activeModel = !model.isEmpty() ? model : DEFAULT_OPENAI_IMAGE_MODEL;
      String sizeStr = formatOpenAiSize(activeModel, size);

      JSONObject payload = new JSONObject();
      payload.put("model", activeModel);
      payload.put("prompt", prompt);
      payload.put("n", 1);
      payload.put("size", sizeStr);
      if (activeModel.toLowerCase(Locale.US).startsWith("dall-e")) {
        payload.put("response_format", "b64_json");
      }

      Map<String, String> headers = buildOpenAiHeaders("application/json");
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          handleOpenAiImageResponse(responseCode, content, error, new Callback() {
            @Override
            public void onResult(String fileName, ImageException e) {
              notifyCreateResult(fileName, e);
            }
          });
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to create image via OpenAI", e);
      notifyError(-1, e.toString());
    }
  }

  private void doDirectOpenAiEditImage(Bitmap source, Bitmap mask, String description) {
    try {
      String endpoint = resolveOpenAiEndpoint("images/edits");
      String activeModel = !model.isEmpty() ? model : DEFAULT_OPENAI_IMAGE_MODEL;
      String sizeStr = formatOpenAiSize(activeModel, size);
      boolean includeResponseFormat = activeModel.toLowerCase(Locale.US).startsWith("dall-e");

      ByteArrayOutputStream sourceBuffer = new ByteArrayOutputStream();
      source.compress(Bitmap.CompressFormat.PNG, 100, sourceBuffer);
      byte[] sourceBytes = sourceBuffer.toByteArray();

      byte[] maskBytes = null;
      if (mask != null) {
        ByteArrayOutputStream maskBuffer = new ByteArrayOutputStream();
        mask.compress(Bitmap.CompressFormat.PNG, 100, maskBuffer);
        maskBytes = maskBuffer.toByteArray();
      }

      String boundary = "----AppInventorImageBot" + UUID.randomUUID().toString().replace("-", "");
      byte[] body = buildMultipartEditBody(boundary, activeModel, description, sizeStr,
          includeResponseFormat, sourceBytes, maskBytes);
      Map<String, String> headers = buildOpenAiHeaders("multipart/form-data; boundary=" + boundary);

      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          handleOpenAiImageResponse(responseCode, content, error, new Callback() {
            @Override
            public void onResult(String fileName, ImageException e) {
              notifyEditResult(fileName, e);
            }
          });
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to edit image via OpenAI", e);
      notifyError(-1, e.toString());
    }
  }

  private void doDirectGeminiImage(String prompt, Bitmap source, Bitmap mask,
      final boolean isEdit) {
    try {
      String activeModel = !model.isEmpty() ? model : DEFAULT_GEMINI_IMAGE_MODEL;
      final String endpoint = resolveGeminiGenerateUrl(activeModel);

      JSONArray parts = new JSONArray();
      if (isEdit && source != null) {
        String effectivePrompt = (mask != null)
            ? "Edit the first image using the second image as a mask. " + prompt
            : prompt;
        parts.put(new JSONObject().put("text", effectivePrompt));
        parts.put(buildGeminiInlineImagePart(source));
        if (mask != null) {
          parts.put(buildGeminiInlineImagePart(mask));
        }
      } else {
        parts.put(new JSONObject().put("text", prompt));
      }

      JSONObject userContent = new JSONObject();
      userContent.put("role", "user");
      userContent.put("parts", parts);

      JSONArray contents = new JSONArray();
      contents.put(userContent);

      JSONArray modalities = new JSONArray();
      modalities.put("TEXT");
      modalities.put("IMAGE");
      JSONObject generationConfig = new JSONObject();
      generationConfig.put("responseModalities", modalities);

      JSONObject payload = new JSONObject();
      payload.put("contents", contents);
      payload.put("generationConfig", generationConfig);

      Map<String, String> headers = new HashMap<>();
      headers.put("Content-Type", "application/json");
      if (apiKey != null && !apiKey.isEmpty()) {
        headers.put("x-goog-api-key", apiKey);
      }

      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          Callback cb = new Callback() {
            @Override
            public void onResult(String fileName, ImageException e) {
              if (isEdit) {
                notifyEditResult(fileName, e);
              } else {
                notifyCreateResult(fileName, e);
              }
            }
          };
          if (error != null) {
            cb.onResult(null, new ImageException(responseCode, extractErrorMessage(error), null));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray candidates = json.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
              cb.onResult(null, new ImageException(responseCode,
                  "No image returned by Gemini", null));
              return;
            }
            JSONObject contentObj = candidates.getJSONObject(0).optJSONObject("content");
            JSONArray respParts = contentObj != null ? contentObj.optJSONArray("parts") : null;
            byte[] imageBytes = null;
            if (respParts != null) {
              for (int i = 0; i < respParts.length(); i++) {
                JSONObject part = respParts.getJSONObject(i);
                JSONObject inlineData = part.optJSONObject("inlineData");
                if (inlineData == null) {
                  inlineData = part.optJSONObject("inline_data");
                }
                if (inlineData != null && inlineData.has("data")) {
                  imageBytes = Base64.decode(inlineData.getString("data"), Base64.DEFAULT);
                  break;
                }
              }
            }
            if (imageBytes == null || imageBytes.length == 0) {
              cb.onResult(null, new ImageException(responseCode,
                  "No image data returned by Gemini", null));
              return;
            }
            String filePath = saveImageFile(imageBytes);
            cb.onResult(filePath, null);
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing Gemini image response", e);
            cb.onResult(null, new ImageException(responseCode, e.toString(), e));
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to call Gemini image API", e);
      notifyError(-1, e.toString());
    }
  }

  private void handleOpenAiImageResponse(int responseCode, byte[] content, String error,
      final Callback callback) {
    if (error != null) {
      callback.onResult(null, new ImageException(responseCode, extractErrorMessage(error), null));
      return;
    }
    try {
      JSONObject json = new JSONObject(new String(content, "UTF-8"));
      JSONArray data = json.getJSONArray("data");
      if (data.length() == 0) {
        callback.onResult(null, new ImageException(responseCode,
            "No image returned by provider", null));
        return;
      }
      JSONObject item = data.getJSONObject(0);
      if (item.has("b64_json") && !item.isNull("b64_json")) {
        byte[] imageBytes = Base64.decode(item.getString("b64_json"), Base64.DEFAULT);
        callback.onResult(saveImageFile(imageBytes), null);
      } else if (item.has("url") && !item.isNull("url")) {
        String imageUrl = item.getString("url");
        HttpUtil.get(LOG_TAG, imageUrl, new HttpUtil.HttpCallback() {
          @Override
          public void onResponse(int imgCode, byte[] imgBytes, String imgError) {
            if (imgError != null) {
              callback.onResult(null, new ImageException(imgCode, imgError, null));
              return;
            }
            try {
              callback.onResult(saveImageFile(imgBytes), null);
            } catch (IOException e) {
              callback.onResult(null, new ImageException(imgCode, e.toString(), e));
            }
          }
        });
      } else {
        callback.onResult(null, new ImageException(responseCode,
            "Response contained neither b64_json nor url", null));
      }
    } catch (Exception e) {
      Log.e(LOG_TAG, "Error parsing OpenAI image response", e);
      callback.onResult(null, new ImageException(responseCode, e.toString(), e));
    }
  }

  private interface Callback {
    void onResult(String fileName, ImageException e);
  }

  private void sendRequest(ImageBotToken.request request, final Callback callback) {
    HttpUtil.post(LOG_TAG, serviceUrl, request.toByteArray(), new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String error) {
        if (error != null) {
          callback.onResult(null, new ImageException(responseCode, error, null));
          return;
        }
        if (responseCode < 200 || responseCode >= 300 || content == null) {
          callback.onResult(null,
              new ImageException(responseCode, "HTTP error " + responseCode, null));
          return;
        }
        try {
          ImageBotToken.response response = ImageBotToken.response.parseFrom(content);
          byte[] imageData = response.getImage().toByteArray();
          callback.onResult(saveImageFile(imageData), null);
        } catch (IOException e) {
          Log.e(LOG_TAG, "Got an IOException", e);
          callback.onResult(null, new ImageException(responseCode, e.toString(), e));
        }
      }
    });
  }

  private void notifyCreateResult(final String fileName, final ImageException e) {
    if (e != null) {
      Log.e(LOG_TAG, "Unable to create image", e);
      notifyError(e.getResponseCode(), e.getResponseMessage());
      return;
    }
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        ImageCreated(fileName);
      }
    });
  }

  private void notifyEditResult(final String fileName, final ImageException e) {
    if (e != null) {
      Log.e(LOG_TAG, "Unable to edit image", e);
      notifyError(e.getResponseCode(), e.getResponseMessage());
      return;
    }
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        ImageEdited(fileName);
      }
    });
  }

  private void notifyError(final int code, final String message) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        ErrorOccurred(code, message);
      }
    });
  }

  private static String saveImageFile(byte[] imageData) throws IOException {
    File outFile = FileUtil.getOutputFile("ImageBot");
    FileOutputStream out = new FileOutputStream(outFile);
    try {
      out.write(imageData);
      out.flush();
    } finally {
      out.close();
    }
    return outFile.getAbsolutePath();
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
      if (bitmap.getWidth() == size && bitmap.getHeight() == size) {
        return bitmap;
      } else {
        bitmap = Bitmap.createScaledBitmap(bitmap, size, size, false);
      }
    }
    return bitmap;
  }

  private Bitmap loadMask(Object mask) throws IOException {
    Bitmap bitmap = loadImage(mask);
    if (bitmap == null) {
      return null;
    }
    if (invert) {
      // Invert the alpha channel
      ColorMatrix transform = new ColorMatrix(new float[] {
          0, 0, 0, 0, 0,
          0, 0, 0, 0, 0,
          0, 0, 0, 0, 0,
          0, 0, 0, -1, 255
      });
      ColorMatrixColorFilter filter = new ColorMatrixColorFilter(transform);
      Paint paint = new Paint();
      paint.setColorFilter(filter);
      Bitmap newBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
      android.graphics.Canvas canvas = new android.graphics.Canvas(newBitmap);
      canvas.drawBitmap(bitmap, 0.0f, 0.0f, paint);
      bitmap = newBitmap;
    }
    return bitmap;
  }

  private boolean isDefaultServiceUrl() {
    return serviceUrl == null || serviceUrl.isEmpty() || serviceUrl.equals(IMAGEBOT_SERVICE_URL);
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

  private String resolveOpenAiEndpoint(String suffix) {
    if (isDefaultServiceUrl()) {
      return DEFAULT_OPENAI_BASE_URL + "/" + suffix;
    }
    String custom = trimTrailingSlash(serviceUrl);
    if (custom.endsWith("/images/generations")) {
      if (suffix.equals("images/generations")) {
        return custom;
      }
      return custom.substring(0, custom.length() - "/images/generations".length()) + "/" + suffix;
    } else if (custom.endsWith("/images/edits")) {
      if (suffix.equals("images/edits")) {
        return custom;
      }
      return custom.substring(0, custom.length() - "/images/edits".length()) + "/" + suffix;
    }
    return custom + "/" + suffix;
  }

  private String resolveGeminiGenerateUrl(String activeModel) {
    if (!isDefaultServiceUrl()) {
      String custom = trimTrailingSlash(serviceUrl);
      if (custom.contains(":generateContent")) {
        return custom;
      }
      int modelsIdx = custom.indexOf("/models/");
      if (modelsIdx != -1) {
        return custom.substring(0, modelsIdx) + "/models/" + activeModel + ":generateContent";
      }
      return custom + "/models/" + activeModel + ":generateContent";
    }
    return DEFAULT_GEMINI_BASE_URL + "/models/" + activeModel + ":generateContent";
  }

  private Map<String, String> buildOpenAiHeaders(String contentType) {
    Map<String, String> headers = new HashMap<>();
    headers.put("Content-Type", contentType);
    if (apiKey != null && !apiKey.isEmpty()) {
      headers.put("Authorization", "Bearer " + apiKey);
    }
    return headers;
  }

  private static String formatOpenAiSize(String activeModel, int requestedSize) {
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

  private static JSONObject buildGeminiInlineImagePart(Bitmap bitmap) throws JSONException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer);
    String encoded = Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP);
    JSONObject inlineData = new JSONObject();
    inlineData.put("mimeType", "image/png");
    inlineData.put("data", encoded);
    return new JSONObject().put("inlineData", inlineData);
  }

  private static byte[] buildMultipartEditBody(String boundary, String activeModel,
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
