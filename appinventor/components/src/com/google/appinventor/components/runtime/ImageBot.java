// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2023-2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime;

import android.graphics.Bitmap;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.util.Log;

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
import com.google.appinventor.components.runtime.util.GenerativeAiUtil;
import com.google.appinventor.components.runtime.util.HttpUtil;

import com.google.protobuf.ByteString;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.json.JSONArray;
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

  private static final String IMAGEBOT_SERVICE_URL = AppInventorFeatures.chatBotHost() + "image/v1";
  private static final String DEFAULT_OPENAI_IMAGE_MODEL = "gpt-image-1";
  private static final String DEFAULT_GEMINI_IMAGE_MODEL = "gemini-2.5-flash-image";

  private String apiKey = "";
  private boolean invert = true;
  private int size = 256;
  private String token = "";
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
    this.token = token == null ? "" : token;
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
    this.apiKey = apiKey == null ? "" : apiKey;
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
    if (url == null || url.trim().isEmpty() || url.trim().equalsIgnoreCase("DEFAULT")) {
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

  @DesignerProperty(editorType = PropertyTypeConstants.PROPERTY_TYPE_CHOICES,
      defaultValue = "openai",
      editorArgs = {"openai", "gemini"})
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
      final Bitmap bitmap = loadSquareImage(source);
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
      final Bitmap bitmap = loadSquareImage(imageSource);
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
  public void ImageCreated(final String fileName) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        EventDispatcher.dispatchEvent(ImageBot.this, "ImageCreated", fileName);
      }
    });
  }

  /**
   * The ImageEdited event will be run when the ImageBot successfully edits an image.
   *
   * @param fileName the location of the edited PNG file.
   */
  @SimpleEvent
  public void ImageEdited(final String fileName) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        EventDispatcher.dispatchEvent(ImageBot.this, "ImageEdited", fileName);
      }
    });
  }

  /**
   * The ErrorOccurred event will be run when an error occurs during processing, such as if you
   * forget to provide an API key or the server is overloaded.
   *
   * @param responseCode the HTTP status code returned by the server
   * @param responseText a description of the error
   */
  @SimpleEvent
  public void ErrorOccurred(final int responseCode, final String responseText) {
    form.runOnUiThread(new Runnable() {
      @Override
      public void run() {
        if (!EventDispatcher.dispatchEvent(ImageBot.this, "ErrorOccurred",
            responseCode, responseText)) {
          form.dispatchErrorOccurredEvent(ImageBot.this, "ErrorOccurred",
              ErrorMessages.ERROR_IMAGEBOT_ERROR, responseCode, responseText);
        }
      }
    });
  }

  // endregion

  private void doCreateImage(String prompt) {
    try {
      String rawToken = (!token.isEmpty() && token.charAt(0) == '%')
          ? token.substring(1) : token;
      byte[] decodedToken = Base58Util.decode(rawToken);
      ImageBotToken.token parsedToken = ImageBotToken.token.parseFrom(decodedToken);
      ImageBotToken.request.Builder builder = ImageBotToken.request.newBuilder()
          .setToken(parsedToken)
          .setSize("" + size)
          .setOperation(ImageBotToken.request.OperationType.CREATE)
          .setPrompt(prompt);
      if (!apiKey.isEmpty()) {
        builder = builder.setApikey(apiKey);
      }
      sendProxyRequest(builder.build(), false);
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to create image", e);
      ErrorOccurred(404, e.toString());
    }
  }

  private void doEditImage(Bitmap source, Bitmap mask, String description) {
    ByteString sourceString = ByteString.copyFrom(GenerativeAiUtil.bitmapToPngBytes(source));
    ByteString maskString = mask != null
        ? ByteString.copyFrom(GenerativeAiUtil.bitmapToPngBytes(mask)) : null;

    String rawToken = (!token.isEmpty() && token.charAt(0) == '%')
        ? token.substring(1) : token;
    ImageBotToken.token parsedToken;
    try {
      byte[] decodedToken = Base58Util.decode(rawToken);
      parsedToken = ImageBotToken.token.parseFrom(decodedToken);
    } catch (IOException e) {
      ErrorOccurred(403, "Invalid Token");
      return;
    }
    ImageBotToken.request.Builder builder = ImageBotToken.request.newBuilder()
        .setToken(parsedToken)
        .setSource(sourceString)
        .setOperation(ImageBotToken.request.OperationType.EDIT)
        .setSize("" + size)
        .setPrompt(description);
    if (!apiKey.isEmpty()) {
      builder = builder.setApikey(apiKey);
    }
    if (maskString != null) {
      builder.setMask(maskString);
    }
    sendProxyRequest(builder.build(), true);
  }

  private void sendProxyRequest(ImageBotToken.request request, final boolean isEdit) {
    HttpUtil.post(LOG_TAG, serviceUrl, request.toByteArray(), new HttpUtil.HttpCallback() {
      @Override
      public void onResponse(int responseCode, byte[] content, String error) {
        if (error != null) {
          ErrorOccurred(responseCode, error);
          return;
        }
        if (responseCode < 200 || responseCode >= 300 || content == null) {
          ErrorOccurred(responseCode, "HTTP error " + responseCode);
          return;
        }
        try {
          ImageBotToken.response response = ImageBotToken.response.parseFrom(content);
          saveAndNotify(response.getImage().toByteArray(), isEdit);
        } catch (IOException e) {
          Log.e(LOG_TAG, "Got an IOException", e);
          ErrorOccurred(responseCode, e.toString());
        }
      }
    });
  }

  private void doDirectCreateImage(String prompt) {
    String normalizedProvider = GenerativeAiUtil.normalizeProvider(provider);
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      doDirectGeminiImage(prompt, null, null, false);
    } else {
      doDirectOpenAiCreateImage(prompt);
    }
  }

  private void doDirectEditImage(Bitmap source, Bitmap mask, String description) {
    String normalizedProvider = GenerativeAiUtil.normalizeProvider(provider);
    if (normalizedProvider.equals("gemini") || normalizedProvider.equals("google")) {
      doDirectGeminiImage(description, source, mask, true);
    } else {
      doDirectOpenAiEditImage(source, mask, description);
    }
  }

  private void doDirectOpenAiCreateImage(String prompt) {
    try {
      final String endpoint = GenerativeAiUtil.resolveOpenAiEndpoint(
          serviceUrl, isDefaultServiceUrl(), "images/generations",
          GenerativeAiUtil.DEFAULT_OPENAI_BASE_URL);
      String activeModel = !model.isEmpty() ? model : DEFAULT_OPENAI_IMAGE_MODEL;
      String sizeStr = GenerativeAiUtil.formatOpenAiImageSize(activeModel, size);

      JSONObject payload = new JSONObject();
      payload.put("model", activeModel);
      payload.put("prompt", prompt);
      payload.put("n", 1);
      payload.put("size", sizeStr);
      if (activeModel.toLowerCase(Locale.US).startsWith("dall-e")) {
        payload.put("response_format", "b64_json");
      }

      Map<String, String> headers = GenerativeAiUtil.buildOpenAiHeaders(
          apiKey, "application/json");
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          handleOpenAiImageResult(responseCode, content, error, false);
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to create image via OpenAI", e);
      ErrorOccurred(-1, e.toString());
    }
  }

  private void doDirectOpenAiEditImage(Bitmap source, Bitmap mask, String description) {
    try {
      final String endpoint = GenerativeAiUtil.resolveOpenAiEndpoint(
          serviceUrl, isDefaultServiceUrl(), "images/edits",
          GenerativeAiUtil.DEFAULT_OPENAI_BASE_URL);
      String activeModel = !model.isEmpty() ? model : DEFAULT_OPENAI_IMAGE_MODEL;
      String sizeStr = GenerativeAiUtil.formatOpenAiImageSize(activeModel, size);
      boolean includeResponseFormat = activeModel.toLowerCase(Locale.US).startsWith("dall-e");

      byte[] sourceBytes = GenerativeAiUtil.bitmapToPngBytes(source);
      byte[] maskBytes = mask != null ? GenerativeAiUtil.bitmapToPngBytes(mask) : null;
      String boundary = "----AppInventorImageBot" + UUID.randomUUID().toString().replace("-", "");
      byte[] body = GenerativeAiUtil.buildMultipartEditBody(boundary, activeModel, description,
          sizeStr, includeResponseFormat, sourceBytes, maskBytes);
      Map<String, String> headers = GenerativeAiUtil.buildOpenAiHeaders(
          apiKey, "multipart/form-data; boundary=" + boundary);

      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          handleOpenAiImageResult(responseCode, content, error, true);
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to edit image via OpenAI", e);
      ErrorOccurred(-1, e.toString());
    }
  }

  private void handleOpenAiImageResult(int responseCode, byte[] content, String error,
      final boolean isEdit) {
    GenerativeAiUtil.decodeOpenAiImageResponse(LOG_TAG, responseCode, content, error,
        new GenerativeAiUtil.ImageDataCallback() {
          @Override
          public void onImage(String revisedPrompt, byte[] imageBytes) {
            if (imageBytes == null || imageBytes.length == 0) {
              ErrorOccurred(responseCode, "Response contained no image data");
              return;
            }
            saveAndNotify(imageBytes, isEdit);
          }

          @Override
          public void onError(int errCode, String errorMessage) {
            ErrorOccurred(errCode, errorMessage);
          }
        });
  }

  private void doDirectGeminiImage(String prompt, Bitmap source, Bitmap mask,
      final boolean isEdit) {
    try {
      String activeModel = !model.isEmpty() ? model : DEFAULT_GEMINI_IMAGE_MODEL;
      final String endpoint = GenerativeAiUtil.resolveGeminiGenerateUrl(
          serviceUrl, isDefaultServiceUrl(), activeModel);

      JSONArray parts = new JSONArray();
      if (isEdit && source != null) {
        String effectivePrompt = (mask != null)
            ? "Edit the first image using the second image as a mask. " + prompt
            : prompt;
        parts.put(new JSONObject().put("text", effectivePrompt));
        parts.put(GenerativeAiUtil.buildGeminiInlineImagePart(source));
        if (mask != null) {
          parts.put(GenerativeAiUtil.buildGeminiInlineImagePart(mask));
        }
      } else {
        parts.put(new JSONObject().put("text", prompt));
      }

      JSONArray contents = new JSONArray()
          .put(new JSONObject().put("role", "user").put("parts", parts));
      JSONObject generationConfig = new JSONObject()
          .put("responseModalities", new JSONArray().put("TEXT").put("IMAGE"));
      JSONObject payload = new JSONObject()
          .put("contents", contents)
          .put("generationConfig", generationConfig);

      Map<String, String> headers = GenerativeAiUtil.buildGeminiHeaders(apiKey);
      byte[] body = payload.toString().getBytes("UTF-8");
      HttpUtil.post(LOG_TAG, endpoint, body, headers, new HttpUtil.HttpCallback() {
        @Override
        public void onResponse(int responseCode, byte[] content, String error) {
          if (error != null) {
            ErrorOccurred(responseCode, GenerativeAiUtil.extractErrorMessage(error));
            return;
          }
          try {
            JSONObject json = new JSONObject(new String(content, "UTF-8"));
            JSONArray candidates = json.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
              ErrorOccurred(responseCode, "No image returned by Gemini");
              return;
            }
            JSONObject contentObj = candidates.getJSONObject(0).optJSONObject("content");
            JSONArray respParts = contentObj != null ? contentObj.optJSONArray("parts") : null;
            byte[] imageBytes = GenerativeAiUtil.extractGeminiInlineImageBytes(respParts);
            if (imageBytes == null || imageBytes.length == 0) {
              ErrorOccurred(responseCode, "No image data returned by Gemini");
              return;
            }
            saveAndNotify(imageBytes, isEdit);
          } catch (Exception e) {
            Log.e(LOG_TAG, "Error parsing Gemini image response", e);
            ErrorOccurred(responseCode, e.toString());
          }
        }
      });
    } catch (Exception e) {
      Log.e(LOG_TAG, "Unable to call Gemini image API", e);
      ErrorOccurred(-1, e.toString());
    }
  }

  private void saveAndNotify(byte[] imageData, boolean isEdit) {
    try {
      File outFile = FileUtil.getOutputFile("ImageBot");
      FileOutputStream out = new FileOutputStream(outFile);
      try {
        out.write(imageData);
        out.flush();
      } finally {
        out.close();
      }
      String path = outFile.getAbsolutePath();
      if (isEdit) {
        ImageEdited(path);
      } else {
        ImageCreated(path);
      }
    } catch (IOException e) {
      ErrorOccurred(ErrorMessages.ERROR_CANNOT_CREATE_FILE, "IO Error Writing Image File");
    }
  }

  private Bitmap loadSquareImage(Object source) throws IOException {
    return GenerativeAiUtil.scaleToSquare(
        GenerativeAiUtil.loadBitmapFromSource(form, source), size);
  }

  private Bitmap loadMask(Object mask) throws IOException {
    Bitmap bitmap = loadSquareImage(mask);
    if (bitmap == null) {
      return null;
    }
    if (invert) {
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
}
