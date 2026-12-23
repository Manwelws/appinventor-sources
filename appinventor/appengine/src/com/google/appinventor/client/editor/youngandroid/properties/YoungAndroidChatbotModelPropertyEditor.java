// -*- mode: java; c-basic-offset: 2; -*-
// Copyright 2024 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.client.editor.youngandroid.properties;

import static com.google.appinventor.client.Ode.MESSAGES;

import com.google.appinventor.client.utils.Promise;

import com.google.appinventor.client.widgets.properties.ChoicePropertyEditor;

import com.google.appinventor.common.version.AppInventorFeatures;

import com.google.gwt.http.client.Request;
import com.google.gwt.http.client.RequestBuilder;
import com.google.gwt.http.client.RequestCallback;
import com.google.gwt.http.client.RequestException;
import com.google.gwt.http.client.Response;
import com.google.gwt.json.client.JSONObject;
import com.google.gwt.json.client.JSONParser;
import com.google.gwt.json.client.JSONValue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;

/**
 * Property editor for chatbot model property
 *
 */
public class YoungAndroidChatbotModelPropertyEditor extends ChoicePropertyEditor {
  private static final Promise<Choice[]> choicePromise =
      new Promise<Choice[]>((resolve, reject) -> {
        String url = AppInventorFeatures.chatBotHost() + "model_list/v1";
        RequestBuilder builder = new RequestBuilder(RequestBuilder.GET, url);

        try {
          String choiceString = getChatProxyInfo("model");
          if (choiceString != null && !choiceString.isEmpty()) {
            resolve.apply(parseModelChoices(choiceString));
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
                String choiceString = getChatProxyInfo("model");
                resolve.apply(parseModelChoices(choiceString));
              } catch (Exception e) {
                reject.apply(new Promise.WrappedException(e));
              }
            }
          });
        } catch (RequestException e) {
          reject.apply(new Promise.WrappedException(e));
        }
      });

  public YoungAndroidChatbotModelPropertyEditor() {
    super(choicePromise);
  }

  private static Choice[] parseModelChoices(String choiceString) {
    ArrayList<Choice> choices = new ArrayList<Choice>();
    if (choiceString != null && !choiceString.isEmpty()) {
      try {
        JSONObject choiceJson =
            JSONParser.parseStrict(choiceString).isObject();
        if (choiceJson != null) {
          Iterator<String> keys = choiceJson.keySet().iterator();
          while (keys.hasNext()) {
            String modelDisplayName = keys.next();
            JSONValue modelJsonValue = choiceJson.get(modelDisplayName);
            if (modelJsonValue != null && modelJsonValue.isString() != null) {
              choices.add(new Choice(
                  modelDisplayName, modelJsonValue.isString().stringValue()));
            }
          }
        }
      } catch (Exception e) {
        // Invalid cached or proxy response: fall back to the default choice.
      }
    }

    ///////////////////////////////////////////////////////////////////////
    // Note that we add the default choice at the end of the list. This  //
    // is because the default evaluates to the empty string, and some    //
    // provider/model pairs also evaluate to the empty string, which is  //
    // to say the "default" should be used in that case. When the value  //
    // of the pull-down is the empty string (or actually, when there are //
    // two entries that evaluate to the same value, then the label of    //
    // the last one is shown in the pull-down.  This way, the last one   //
    // will be "default" for the empty string. Sorry if this is          //
    // confusing!                                                        //
    ///////////////////////////////////////////////////////////////////////
    choices.add(new Choice(MESSAGES.defaultText(), ""));
    return choices.toArray(new Choice[choices.size()]);
  }

  // Note: top.chatproxinfo[item] is a json object. But we stringify it
  // here so we don't have to deal with passing a JSON object from Javascript
  // back to the java world. Ok, so I'm lazy.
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
