// -*- mode: swift; swift-mode:basic-offset: 2; -*-
// Copyright 2023-2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

import Foundation
import Base58Swift

// URL where we can reach the ChatBot
let CHATBOT_HOST: URL! = URL(string:  "https://chatbot.appinventor.mit.edu/")
let kRequestError: Int32 = -1

struct ProviderResponse: Decodable {
  var provider: [String]
  var model: [String:String]
}

open class ChatBot: ProxiedComponent<ChatBot_token, ChatBot_request, ChatBot_response> {
  private static let SERVICE_URL = CHATBOT_HOST.appendingPathComponent("chat/v1")
  private var _uuid = ""
  private var _serviceURL = "DEFAULT"
  private let historyQueue = DispatchQueue(label: "com.appinventor.ChatBot.history")
  private var conversationHistory: [[String: Any]] = []
  private var conversationEpoch: Int = 0

  @objc public init(_ container: ComponentContainer) {
    super.init(container, ChatBot.SERVICE_URL)
  }

  // MARK: Properties

  @objc open var Apikey: String {
    get {
      return ApiKey
    }
    set {
      ApiKey = newValue
    }
  }
  @objc open var Model: String = ""
  @objc open var Provider: String = "chatgpt"
  @objc open var ServiceURL: String {
    get {
      return _serviceURL
    }
    set {
      _serviceURL = newValue
      if newValue.isEmpty || newValue.caseInsensitiveCompare("DEFAULT") == .orderedSame {
        _serviceURL = "DEFAULT"
        super.url = ChatBot.SERVICE_URL
      } else if let url = URL(string: newValue) {
        super.url = url
      }
    }
  }
  @objc open var System: String = ""
  @objc open var UseProxy: Bool = true
  @objc open var MaxTokens: Int32 = 0

  // MARK: Methods

  @objc open func ResetConversation() {
    historyQueue.sync {
      conversationEpoch += 1
      _uuid = ""
      conversationHistory.removeAll()
    }
  }

  @objc open func Converse(_ message: String) {
    let requestEpoch = historyQueue.sync { conversationEpoch }
    if !UseProxy {
      directConverse(message, imageData: nil, requestEpoch: requestEpoch)
      return
    }
    do {
      try doRequest(configuration: {
        $0.uuid = _uuid
        $0.question = message
        if _uuid.isEmpty && !System.isEmpty {
          $0.system = System
        }
        $0.provider = Provider
        if !Model.isEmpty {
          $0.model = Model
        }
      }) {
        if let error = $2 {
          self.ErrorOccurred($0, (error as? ProxyError)?.message ?? error.localizedDescription)
        } else if let response = $1 {
          self.updateUuidIfCurrent(requestEpoch, response.uuid)
          self.GotResponse(response.answer)
        }
      }
    } catch {
      self.ErrorOccurred(kRequestError, "\(error)")
    }
  }

  @objc open func ConverseWithImage(_ message: String, _ source: AnyObject) {
    guard let sourceData = loadImageData(source, resize: 1024) else {
      ErrorOccurred(kUnableToLoadSourceError, "Unable to load source")
      return
    }
    let requestEpoch = historyQueue.sync { conversationEpoch }
    if !UseProxy {
      directConverse(message, imageData: sourceData, requestEpoch: requestEpoch)
      return
    }
    print("Image size: \(sourceData.count)")
    do {
      try doRequest(configuration: {
        $0.uuid = _uuid
        $0.question = message
        if _uuid.isEmpty && !System.isEmpty {
          $0.system = System
        }
        $0.provider = Provider
        if !Model.isEmpty {
          $0.model = Model
        }
        $0.inputimage = sourceData
      }) {
        if let error = $2 {
          self.ErrorOccurred($0, (error as? ProxyError)?.message ?? error.localizedDescription)
        } else if let response = $1 {
          self.updateUuidIfCurrent(requestEpoch, response.uuid)
          self.GotResponse(response.answer)
        }
      }
    } catch {
      self.ErrorOccurred(kRequestError, "\(error)")
    }
  }

  @objc open func CreateImage(_ prompt: String) {
    let requestEpoch = historyQueue.sync { conversationEpoch }
    if !UseProxy {
      directCreateImage(prompt)
      return
    }
    do {
      try doRequest(configuration: {
        $0.uuid = _uuid
        $0.question = prompt
        $0.doimage = true
        if _uuid.isEmpty && !System.isEmpty {
          $0.system = System
        }
        $0.provider = Provider
        if !Model.isEmpty {
          $0.model = Model
        }
      }) {
        if let error = $2 {
          self.ErrorOccurred($0, (error as? ProxyError)?.message ?? error.localizedDescription)
        } else if let response = $1 {
          self.updateUuidIfCurrent(requestEpoch, response.uuid)
          let imagePath: String
          if response.hasOutputimage {
            imagePath = (try? saveImage(response.outputimage)) ?? ""
          } else {
            imagePath = ""
          }
          self.GotResponseWithImage(response.answer, imagePath)
        }
      }
    } catch {
      self.ErrorOccurred(kRequestError, "\(error)")
    }
  }

  @objc open func GetModels() {
    if !UseProxy {
      directGetModels()
      return
    }
    fetchProviders { self.GotModels($0.model.values.filter { !$0.isEmpty }) }
  }

  @objc open func GetProviders() {
    if !UseProxy {
      GotProviders(["openai", "gemini", "anthropic", "ollama"])
      return
    }
    fetchProviders { self.GotProviders($0.provider) }
  }

  private var directProvider: String {
    return Provider.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  }

  private func directOpenAIURLs() -> (chat: URL, image: URL, models: URL)? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    let root: String
    if service.isEmpty || service.caseInsensitiveCompare("DEFAULT") == .orderedSame {
      root = directProvider == "ollama" ? "http://localhost:11434/v1" :
          "https://api.openai.com/v1"
    } else {
      let trimmed = service.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
      if trimmed.hasSuffix("/chat/completions") {
        root = String(trimmed.dropLast("/chat/completions".count))
      } else if trimmed.hasSuffix("/images/generations") {
        root = String(trimmed.dropLast("/images/generations".count))
      } else {
        root = trimmed
      }
    }
    guard let chat = URL(string: root + "/chat/completions"),
          let image = URL(string: root + "/images/generations"),
          let models = URL(string: root + "/models") else {
      return nil
    }
    return (chat, image, models)
  }

  private func directGeminiBaseURL() -> URL? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    if service.isEmpty || service.caseInsensitiveCompare("DEFAULT") == .orderedSame {
      return URL(string: "https://generativelanguage.googleapis.com/v1beta")
    }
    let trimmed = service.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    if let range = trimmed.range(of: "/models/") {
      return URL(string: String(trimmed[..<range.lowerBound]))
    }
    return URL(string: trimmed)
  }

  private func directGeminiGenerateURL(model: String) -> URL? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    if !service.isEmpty && service.caseInsensitiveCompare("DEFAULT") != .orderedSame {
      let trimmed = service.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
      if trimmed.contains(":generateContent") {
        return URL(string: trimmed)
      }
    }
    return directGeminiBaseURL()?.appendingPathComponent("models")
        .appendingPathComponent("\(model):generateContent")
  }

  private func directAnthropicURLs() -> (messages: URL, models: URL)? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    let trimmed = (service.isEmpty || service.caseInsensitiveCompare("DEFAULT") == .orderedSame ?
        "https://api.anthropic.com/v1" : service)
        .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    let root = trimmed.hasSuffix("/messages") ?
        String(trimmed.dropLast("/messages".count)) : trimmed
    guard let messages = URL(string: root + "/messages"),
          let models = URL(string: root + "/models") else {
      return nil
    }
    return (messages, models)
  }

  private func directRequest(_ url: URL, method: String = "POST",
                             headers: [String: String] = [:], body: Data? = nil,
                             completion: @escaping (Int32, Data?, Error?) -> Void) {
    var request = URLRequest(url: url)
    request.httpMethod = method
    request.httpBody = body
    headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
    if body != nil && headers["Content-Type"] == nil {
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    }
    URLSession.shared.dataTask(with: request) { data, response, error in
      let code = Int32((response as? HTTPURLResponse)?.statusCode ?? Int(kRequestError))
      if let error = error {
        completion(code, data, error)
      } else if let response = response as? HTTPURLResponse,
                !(200...299).contains(response.statusCode) {
        let raw = data.flatMap { String(data: $0, encoding: .utf8) } ??
            "HTTP \(response.statusCode)"
        let message = self.extractErrorMessage(raw)
        completion(code, data, ProxyError(message: message))
      } else {
        completion(code, data, nil)
      }
    }.resume()
  }

  private func directJSON(_ object: Any, completion: @escaping (Data?) -> Void) {
    do {
      completion(try JSONSerialization.data(withJSONObject: object))
    } catch {
      ErrorOccurred(kRequestError, "\(error)")
      completion(nil)
    }
  }

  private func extractErrorMessage(_ raw: String) -> String {
    guard let data = raw.data(using: .utf8),
          let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
      return raw
    }
    if let errObj = json["error"] as? [String: Any], let msg = errObj["message"] as? String {
      return msg
    }
    if let msg = json["message"] as? String {
      return msg
    }
    return raw
  }

  private func directHandleError(_ code: Int32, _ error: Error?) {
    if let error = error {
      ErrorOccurred(code, (error as? ProxyError)?.message ?? error.localizedDescription)
    } else {
      ErrorOccurred(kRequestError, "No response returned by service")
    }
  }

  private func directConverse(_ message: String, imageData: Data?, requestEpoch: Int) {
    switch directProvider {
    case "gemini", "google":
      directGeminiConverse(message, imageData: imageData, requestEpoch: requestEpoch)
    case "anthropic", "claude":
      directAnthropicConverse(message, imageData: imageData, requestEpoch: requestEpoch)
    default:
      directOpenAIConverse(message, imageData: imageData, requestEpoch: requestEpoch)
    }
  }

  private func directOpenAIConverse(_ message: String, imageData: Data?, requestEpoch: Int) {
    guard let urls = directOpenAIURLs() else {
      ErrorOccurred(kRequestError, "Unable to parse service URL")
      return
    }
    var history = historyQueue.sync { conversationHistory }
    if !System.isEmpty {
      history.insert(["role": "system", "content": System], at: 0)
    }
    let content = openAIContent(message, imageData: imageData)
    history.append(["role": "user", "content": content])
    var payload: [String: Any] = [
      "model": Model.isEmpty ? (directProvider == "ollama" ? "gemma3" : "gpt-4o-mini") : Model,
      "messages": history
    ]
    if MaxTokens > 0 {
      payload["max_completion_tokens"] = Int(MaxTokens)
    }
    let headers = directOpenAIHeaders()
    directJSON(payload) { body in
      guard let body = body else { return }
      self.directRequest(urls.chat, headers: headers, body: body) { code, data, error in
        guard error == nil, let data = data else {
          self.directHandleError(code, error)
          return
        }
        do {
          let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
          let choices = json?["choices"] as? [[String: Any]]
          let choice = choices?.first?["message"] as? [String: Any]
          guard let answer = choice?["content"] as? String else {
            self.ErrorOccurred(code, "Invalid response from service")
            return
          }
          self.appendTurnIfCurrent(requestEpoch, content, answer)
          self.GotResponse(answer)
        } catch {
          self.ErrorOccurred(code, "\(error)")
        }
      }
    }
  }

  private func directOpenAIHeaders() -> [String: String] {
    var headers: [String: String] = [:]
    if !ApiKey.isEmpty {
      headers["Authorization"] = "Bearer \(ApiKey)"
    }
    return headers
  }

  private func directGeminiConverse(_ message: String, imageData: Data?, requestEpoch: Int) {
    let model = Model.isEmpty ? "gemini-2.5-flash" : Model
    guard let endpoint = directGeminiGenerateURL(model: model) else {
      ErrorOccurred(kRequestError, "Unable to parse service URL")
      return
    }
    let history = historyQueue.sync { conversationHistory }
    var contents = history.compactMap { turn -> [String: Any]? in
      guard let role = turn["role"] as? String,
            let parts = self.geminiParts(turn["content"]) else {
        return nil
      }
      return ["role": role == "assistant" ? "model" : "user",
              "parts": parts]
    }
    var parts: [[String: Any]] = [["text": message]]
    if let imageData = imageData {
      parts.append(["inlineData": [
        "mimeType": "image/png", "data": imageData.base64EncodedString()
      ]])
    }
    contents.append(["role": "user", "parts": parts])
    directGeminiRequest(endpoint, contents: contents, imageMode: false) { code, json, error in
      guard error == nil, let json = json else {
        self.directHandleError(code, error)
        return
      }
      let answer = self.geminiText(json)
      guard !answer.isEmpty else {
        self.ErrorOccurred(code, "Invalid response from service")
        return
      }
      self.appendTurnIfCurrent(requestEpoch, self.openAIContent(message, imageData: imageData),
                               answer)
      self.GotResponse(answer)
    }
  }

  private func directAnthropicConverse(_ message: String, imageData: Data?, requestEpoch: Int) {
    guard let urls = directAnthropicURLs() else {
      ErrorOccurred(kRequestError, "Unable to parse service URL")
      return
    }
    let history = historyQueue.sync { conversationHistory }
    var messages = history.compactMap { turn -> [String: Any]? in
      guard let role = turn["role"] as? String,
            let content = self.anthropicContent(turn["content"]) else {
        return nil
      }
      return ["role": role, "content": content]
    }
    let userContent = openAIContent(message, imageData: imageData)
    messages.append(["role": "user", "content": anthropicContent(userContent) ?? message])
    var payload: [String: Any] = [
      "model": Model.isEmpty ? "claude-sonnet-4-6" : Model,
      "max_tokens": MaxTokens > 0 ? Int(MaxTokens) : 4096,
      "messages": messages
    ]
    if !System.isEmpty {
      payload["system"] = System
    }
    var headers = [
      "x-api-key": ApiKey,
      "anthropic-version": "2023-06-01"
    ]
    if ApiKey.isEmpty {
      headers.removeValue(forKey: "x-api-key")
    }
    directJSON(payload) { body in
      guard let body = body else { return }
      self.directRequest(urls.messages, headers: headers, body: body) { code, data, error in
        guard error == nil, let data = data else {
          self.directHandleError(code, error)
          return
        }
        do {
          let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
          let parts = json?["content"] as? [[String: Any]]
          let answer = parts?.compactMap { $0["text"] as? String }.joined() ?? ""
          guard !answer.isEmpty else {
            self.ErrorOccurred(code, "Invalid response from service")
            return
          }
          self.appendTurnIfCurrent(requestEpoch, userContent, answer)
          self.GotResponse(answer)
        } catch {
          self.ErrorOccurred(code, "\(error)")
        }
      }
    }
  }

  private func directGeminiRequest(_ endpoint: URL, contents: [[String: Any]],
                                  imageMode: Bool,
                                  completion: @escaping (Int32, [String: Any]?, Error?) -> Void) {
    var payload: [String: Any] = ["contents": contents]
    if !System.isEmpty && !imageMode {
      payload["systemInstruction"] = ["parts": [["text": System]]]
    }
    var generationConfig: [String: Any] = [:]
    if MaxTokens > 0 {
      generationConfig["maxOutputTokens"] = Int(MaxTokens)
    }
    if imageMode {
      generationConfig["responseModalities"] = ["TEXT", "IMAGE"]
    }
    if !generationConfig.isEmpty {
      payload["generationConfig"] = generationConfig
    }
    directJSON(payload) { body in
      guard let body = body else { return }
      var headers: [String: String] = [:]
      if !self.ApiKey.isEmpty {
        headers["x-goog-api-key"] = self.ApiKey
      }
      self.directRequest(endpoint, headers: headers, body: body) { code, data, error in
        guard error == nil, let data = data else {
          completion(code, nil, error)
          return
        }
        do {
          completion(code, try JSONSerialization.jsonObject(with: data) as? [String: Any], nil)
        } catch {
          completion(code, nil, error)
        }
      }
    }
  }

  private func geminiText(_ json: [String: Any]) -> String {
    let candidates = json["candidates"] as? [[String: Any]]
    let content = candidates?.first?["content"] as? [String: Any]
    let parts = content?["parts"] as? [[String: Any]]
    return parts?.compactMap { $0["text"] as? String }.joined() ?? ""
  }

  private func openAIContent(_ message: String, imageData: Data?) -> Any {
    guard let imageData = imageData else { return message }
    return [
      ["type": "text", "text": message],
      ["type": "image_url", "image_url": [
        "url": "data:image/png;base64,\(imageData.base64EncodedString())"
      ]]
    ]
  }

  private func geminiParts(_ content: Any?) -> [[String: Any]]? {
    if let text = content as? String {
      return [["text": text]]
    }
    guard let content = content as? [[String: Any]] else { return nil }
    var parts: [[String: Any]] = []
    for item in content {
      if let text = item["text"] as? String {
        parts.append(["text": text])
      } else if let imageURL = item["image_url"] as? [String: Any],
                let url = imageURL["url"] as? String,
                let prefix = url.range(of: "base64,"),
                let imageData = Data(base64Encoded: String(url[prefix.upperBound...])) {
        parts.append(["inlineData": [
          "mimeType": "image/png", "data": imageData.base64EncodedString()
        ]])
      }
    }
    return parts
  }

  private func anthropicContent(_ content: Any?) -> Any? {
    if let text = content as? String {
      return text
    }
    guard let content = content as? [[String: Any]] else { return nil }
    var parts: [[String: Any]] = []
    for item in content {
      if let text = item["text"] as? String {
        parts.append(["type": "text", "text": text])
      } else if let imageURL = item["image_url"] as? [String: Any],
                let url = imageURL["url"] as? String,
                let prefix = url.range(of: "base64,") {
        parts.append(["type": "image", "source": [
          "type": "base64", "media_type": "image/png",
          "data": String(url[prefix.upperBound...])
        ]])
      }
    }
    return parts
  }

  private func updateUuidIfCurrent(_ requestEpoch: Int, _ newUuid: String) {
    historyQueue.sync {
      if conversationEpoch == requestEpoch {
        _uuid = newUuid
      }
    }
  }

  private func appendTurnIfCurrent(_ requestEpoch: Int, _ userContent: Any, _ answer: String) {
    historyQueue.sync {
      if conversationEpoch == requestEpoch {
        conversationHistory.append(["role": "user", "content": userContent])
        conversationHistory.append(["role": "assistant", "content": answer])
      }
    }
  }

  private func directCreateImage(_ prompt: String) {
    switch directProvider {
    case "gemini", "google":
      let model = Model.isEmpty ? "gemini-2.5-flash-image" : Model
      guard let endpoint = directGeminiGenerateURL(model: model) else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      directGeminiRequest(endpoint,
                          contents: [["role": "user", "parts": [["text": prompt]]]],
                          imageMode: true) { code, json, error in
        guard error == nil, let json = json else {
          self.directHandleError(code, error)
          return
        }
        let candidates = json["candidates"] as? [[String: Any]]
        let parts = (candidates?.first?["content"] as? [String: Any])?["parts"] as? [[String: Any]]
        let text = self.geminiText(json)
        let image = parts?.compactMap { part -> Data? in
          let inline = (part["inlineData"] as? [String: Any]) ??
              (part["inline_data"] as? [String: Any])
          guard let encoded = inline?["data"] as? String else { return nil }
          return Data(base64Encoded: encoded)
        }.first
        do {
          let path: String
          if let image = image {
            path = try saveImage(image)
          } else {
            path = ""
          }
          self.GotResponseWithImage(text, path)
        } catch {
          self.ErrorOccurred(kSaveFileError, "\(error)")
        }
      }
    case "anthropic", "claude":
      ErrorOccurred(kRequestError, "Anthropic does not support image generation directly")
    default:
      guard let urls = directOpenAIURLs() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      var payload: [String: Any] = [
        "model": Model.isEmpty ? "gpt-image-1" : Model,
        "prompt": prompt,
        "size": "1024x1024",
        "n": 1
      ]
      let model = payload["model"] as? String ?? ""
      if model.lowercased().hasPrefix("dall-e") {
        payload["response_format"] = "b64_json"
      }
      directJSON(payload) { body in
        guard let body = body else { return }
        self.directRequest(urls.image, headers: self.directOpenAIHeaders(), body: body) {
          code, data, error in
          guard error == nil, let data = data else {
            self.directHandleError(code, error)
            return
          }
          self.handleOpenAIImageResponse(code, data) { revised, path in
            self.GotResponseWithImage(revised, path)
          }
        }
      }
    }
  }

  private func handleOpenAIImageResponse(_ code: Int32, _ data: Data,
                                        completion: @escaping (String, String) -> Void) {
    do {
      let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
      guard let image = (json?["data"] as? [[String: Any]])?.first else {
        ErrorOccurred(code, "Invalid image response from service")
        return
      }
      let revised = image["revised_prompt"] as? String ?? ""
      if let encoded = image["b64_json"] as? String, let imageData = Data(base64Encoded: encoded) {
        do {
          completion(revised, try saveImage(imageData))
        } catch {
          ErrorOccurred(kSaveFileError, "\(error)")
        }
      } else if let value = image["url"] as? String, let url = URL(string: value) {
        URLSession.shared.dataTask(with: url) { imageData, response, error in
          guard error == nil, let imageData = imageData else {
            self.directHandleError(code, error)
            return
          }
          if let response = response as? HTTPURLResponse,
             !(200...299).contains(response.statusCode) {
            self.ErrorOccurred(Int32(response.statusCode), "Unable to download generated image")
            return
          }
          do {
            completion(revised, try saveImage(imageData))
          } catch {
            self.ErrorOccurred(kSaveFileError, "\(error)")
          }
        }.resume()
      } else {
        ErrorOccurred(code, "Image response did not contain image data")
      }
    } catch {
      ErrorOccurred(code, "\(error)")
    }
  }

  private func directGetModels() {
    switch directProvider {
    case "gemini", "google":
      guard let base = directGeminiBaseURL() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      let url = base.appendingPathComponent("models")
      var headers: [String: String] = [:]
      if !ApiKey.isEmpty { headers["x-goog-api-key"] = ApiKey }
      directFetchModels(url, headers: headers, key: "models", idKey: "name", stripPrefix: "models/")
    case "anthropic", "claude":
      guard let urls = directAnthropicURLs() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      var headers = ["x-api-key": ApiKey, "anthropic-version": "2023-06-01"]
      if ApiKey.isEmpty { headers.removeValue(forKey: "x-api-key") }
      directFetchModels(urls.models, headers: headers, key: "data", idKey: "id")
    default:
      guard let urls = directOpenAIURLs() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      directFetchModels(urls.models, headers: directOpenAIHeaders(), key: "data", idKey: "id")
    }
  }

  private func directFetchModels(_ url: URL, headers: [String: String], key: String, idKey: String,
                                stripPrefix: String = "") {
    directRequest(url, method: "GET", headers: headers) { code, data, error in
      guard error == nil, let data = data else {
        self.directHandleError(code, error)
        return
      }
      do {
        let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        let models = (json?[key] as? [[String: Any]])?.compactMap { $0[idKey] as? String }
          .map { $0.hasPrefix(stripPrefix) ? String($0.dropFirst(stripPrefix.count)) : $0 } ?? []
        self.GotModels(models)
      } catch {
        self.ErrorOccurred(code, "\(error)")
      }
    }
  }

  private func fetchProviders(_ callback: @escaping (ProviderResponse) -> ()) {
    let session = URLSession.shared
    let task = session.dataTask(with: apiUrl) { data, response, error in
      if let error = error {
        self.ErrorOccurred(Int32((response as? HTTPURLResponse)?.statusCode ?? Int(kRequestError)), "\(error)")
        return
      }
      guard let data = data else {
        self.ErrorOccurred(kRequestError, "No data returned by server")
        return
      }
      do {
        let modelInfo = try JSONDecoder().decode(ProviderResponse.self, from: data)
        callback(modelInfo)
      } catch {
        print("\(error)")
        self.ErrorOccurred(kRequestError, "\(error)")
      }
    }
    task.priority = 1.0
    task.resume()
  }

  // MARK: Events

  @objc open func GotResponse(_ responseText: String) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "GotResponse",
                                    arguments: responseText as NSString)
    }
  }

  @objc open func GotResponseWithImage(_ responseText: String, _ responseImage: String) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "GotResponseWithImage",
                                    arguments: responseText as NSString, responseImage as NSString)
    }
  }

  @objc open func ErrorOccurred(_ responseCode: Int32, _ responseText: String) {
    DispatchQueue.main.async {
      if !EventDispatcher.dispatchEvent(of: self, called: "ErrorOccurred",
                                        arguments: responseCode as AnyObject,
                                        responseText as AnyObject) {
        self._form?.dispatchErrorOccurredEvent(self, "ErrorOccurred",
            ErrorMessage.ERROR_CHATBOT_ERROR, responseCode as AnyObject, responseText as AnyObject)
      }
    }
  }

  @objc open func GotModels(_ models: [String]) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "GotModels", arguments: models as NSArray)
    }
  }

  @objc open func GotProviders(_ providers: [String]) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "GotProviders", arguments: providers as NSArray)
    }
  }
}

extension ChatBot_request: HasToken {
  public typealias T = ChatBot_token
}

extension ChatBot_response: HasResponse {
  public typealias T = String

  public var response: String {
    return self.answer
  }
}
