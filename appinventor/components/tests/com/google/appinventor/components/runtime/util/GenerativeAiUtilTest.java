// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.components.runtime.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Unit tests for {@link GenerativeAiUtil}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 23, manifest = "tests/AndroidManifest.xml")
public class GenerativeAiUtilTest {

  @Test
  public void testResolveOpenAiEndpointHandlesSuffixesAndTrailingSlashes() {
    assertEquals("https://api.openai.com/v1/chat/completions",
        GenerativeAiUtil.resolveOpenAiEndpoint("DEFAULT", true, "chat/completions",
            GenerativeAiUtil.DEFAULT_OPENAI_BASE_URL));
    assertEquals("https://openrouter.ai/api/v1/models",
        GenerativeAiUtil.resolveOpenAiEndpoint("https://openrouter.ai/api/v1/chat/completions/",
            false, "models", GenerativeAiUtil.DEFAULT_OPENAI_BASE_URL));
    assertEquals("https://my.host/v1/images/edits",
        GenerativeAiUtil.resolveOpenAiEndpoint("https://my.host/v1/images/generations/",
            false, "images/edits", GenerativeAiUtil.DEFAULT_OPENAI_BASE_URL));
  }

  @Test
  public void testResolveGeminiUrls() {
    assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
        GenerativeAiUtil.resolveGeminiGenerateUrl("DEFAULT", true, "gemini-2.5-flash"));
    assertEquals("https://custom.proxy/v1beta/models/custom:generateContent",
        GenerativeAiUtil.resolveGeminiGenerateUrl(
            "https://custom.proxy/v1beta/models/custom:generateContent/",
            false, "ignored"));
    assertEquals("https://custom.proxy/v1beta",
        GenerativeAiUtil.resolveGeminiBaseUrl(
            "https://custom.proxy/v1beta/models/gemini-2.5-flash:generateContent",
            false));
  }

  @Test
  public void testResolveAnthropicEndpoints() {
    assertEquals("https://api.anthropic.com/v1/messages",
        GenerativeAiUtil.resolveAnthropicEndpoint("DEFAULT", true, "messages"));
    assertEquals("https://proxy.example/anthropic/models",
        GenerativeAiUtil.resolveAnthropicEndpoint("https://proxy.example/anthropic/messages/",
            false, "models"));
  }

  @Test
  public void testScaleProportionallyPreservesAspectRatioAndAvoidsUpscaling() {
    Bitmap small = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888);
    assertSame(small, GenerativeAiUtil.scaleProportionally(small, 1024));

    Bitmap wide = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888);
    Bitmap scaled = GenerativeAiUtil.scaleProportionally(wide, 1024);
    assertEquals(1024, scaled.getWidth());
    assertEquals(512, scaled.getHeight());
  }

  @Test
  public void testExtractOpenAiMessageTextHandlesStringAndArrayContent() throws Exception {
    JSONObject strMsg = new JSONObject().put("content", "Plain answer");
    assertEquals("Plain answer", GenerativeAiUtil.extractOpenAiMessageText(strMsg));

    JSONArray parts = new JSONArray()
        .put(new JSONObject().put("type", "text").put("text", "Part 1 "))
        .put(new JSONObject().put("type", "text").put("text", "Part 2"));
    JSONObject arrMsg = new JSONObject().put("content", parts);
    assertEquals("Part 1 Part 2", GenerativeAiUtil.extractOpenAiMessageText(arrMsg));
  }

  @Test
  public void testFormatOpenAiImageSizeAndExtractErrorMessage() {
    assertEquals("256x256", GenerativeAiUtil.formatOpenAiImageSize("dall-e-2", 256));
    assertEquals("512x512", GenerativeAiUtil.formatOpenAiImageSize("dall-e-2", 300));
    assertEquals("1024x1024", GenerativeAiUtil.formatOpenAiImageSize("gpt-image-1", 256));
    assertEquals("Bad key",
        GenerativeAiUtil.extractErrorMessage("{\"error\":{\"message\":\"Bad key\"}}"));
    assertEquals("Plain failure", GenerativeAiUtil.extractErrorMessage("Plain failure"));
  }
}
