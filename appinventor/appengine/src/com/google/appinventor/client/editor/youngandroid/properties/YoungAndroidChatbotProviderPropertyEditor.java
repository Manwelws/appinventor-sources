// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2024 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.client.editor.youngandroid.properties;

import com.google.appinventor.client.utils.Promise;

import com.google.appinventor.client.widgets.properties.ChoicePropertyEditor;

import com.google.appinventor.common.version.AppInventorFeatures;

import com.google.gwt.http.client.Request;
import com.google.gwt.http.client.RequestBuilder;
import com.google.gwt.http.client.RequestCallback;
import com.google.gwt.http.client.RequestException;
import com.google.gwt.http.client.Response;
import com.google.gwt.json.client.JSONArray;
import com.google.gwt.json.client.JSONParser;
import com.google.gwt.json.client.JSONValue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Property editor for chatbot provider property
 *
 */
public class YoungAndroidChatbotProviderPropertyEditor extends ChoicePropertyEditor {
  private static final Promise<Choice[]> choicePromise =
      new Promise<Choice[]>((resolve, reject) -> {
        String url = AppInventorFeatures.chatBotHost() + "model_list/v1";
        RequestBuilder builder = new RequestBuilder(RequestBuilder.GET, url);

        try {
          String choiceString = getChatProxyInfo("provider");
          if (choiceString != null && !choiceString.isEmpty()) {
            resolve.apply(parseProviderChoices(choiceString));
            return;
          }
          builder.sendRequest(null, new RequestCallback() {
            @Override
            public void onError(Request request, Throwable exception) {
              reject.apply(new Promise.WrappedException(exception));
            }

            @Override
            public void onResponseReceived(Request request, Response response) {
              try {
                int statusCode = response.getStatusCode();
                if (statusCode != Response.SC_OK) {
                  reject.apply(new Promise.WrappedException(
                      new IOException("Bad Response Code " + statusCode)));
                  return;
                }
                String choiceInfo = response.getText();
                setChatProxInfo(choiceInfo);
                String choiceString = getChatProxyInfo("provider");
                resolve.apply(parseProviderChoices(choiceString));
              } catch (Exception e) {
                reject.apply(new Promise.WrappedException(e));
              }
            }
          });
        } catch (RequestException e) {
          reject.apply(new Promise.WrappedException(e));
        }
      });

  public YoungAndroidChatbotProviderPropertyEditor() {
    super(choicePromise);
  }

  private static final List<String> DIRECT_PROVIDERS =
      Arrays.asList("openai", "gemini", "anthropic", "ollama");

  private static Choice[] parseProviderChoices(String choiceString) {
    Set<String> providerNames = new LinkedHashSet<String>();
    if (choiceString != null && !choiceString.isEmpty()) {
      try {
        JSONArray providerArray =
            JSONParser.parseStrict(choiceString).isArray();
        if (providerArray != null) {
          for (int i = 0; i < providerArray.size(); i++) {
            JSONValue item = providerArray.get(i);
            if (item != null && item.isString() != null) {
              String value = item.isString().stringValue();
              if (!value.isEmpty()) {
                providerNames.add(value);
              }
            }
          }
        }
      } catch (Exception e) {
        // Fall through to ensure direct-API providers are still selectable.
      }
    }
    providerNames.addAll(DIRECT_PROVIDERS);
    ArrayList<Choice> choices = new ArrayList<Choice>(providerNames.size());
    for (String name : providerNames) {
      choices.add(new Choice(name, name));
    }
    return choices.toArray(new Choice[choices.size()]);
  }

  private static native String getChatProxyInfo(String item) /*-{
    if (top.chatproxyinfo && top.chatproxyinfo[item] !== undefined
        && top.chatproxyinfo[item] !== null) {
      return JSON.stringify(top.chatproxyinfo[item]);
    }
    return null;
  }-*/;

  private static native void setChatProxInfo(String info) /*-{
    top.chatproxyinfo = JSON.parse(info);
  }-*/;

}
