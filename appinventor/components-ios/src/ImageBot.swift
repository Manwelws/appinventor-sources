// -*- mode: swift; swift-mode:basic-offset: 2; -*-
// Copyright 2023-2026 MIT, All rights reserved
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

import Foundation

let kSaveFileError: Int32 = -2
let kUnableToLoadSourceError: Int32 = -3
let kNoResponseError: Int32 = -4

open class ImageBot: ProxiedComponent<ImageBot_token, ImageBot_request, ImageBot_response> {
  private static let SERVICE_URL = CHATBOT_HOST.appendingPathComponent("image/v1")
  private var _serviceURL = "DEFAULT"
  public static let sRGB: CGColorSpace! = CGColorSpace(name: CGColorSpace.sRGB)
  public static let context = CIContext(options: [CIContextOption.outputColorSpace : NSNull()])

  @objc public init(_ parent: ComponentContainer) {
    super.init(parent, ImageBot.SERVICE_URL)
  }

  // MARK: Properties

  @objc open var InvertMask: Bool = true
  @objc open var Size: Int32 = 256 {
    didSet {
      if Size <= 0 {
        Size = 1
      }
    }
  }
  @objc open var ServiceURL: String {
    get {
      return _serviceURL
    }
    set {
      let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
      if trimmed.isEmpty || trimmed.caseInsensitiveCompare("DEFAULT") == .orderedSame {
        _serviceURL = "DEFAULT"
        super.url = ImageBot.SERVICE_URL
      } else {
        _serviceURL = trimmed
        if let url = URL(string: trimmed) {
          super.url = url
        }
      }
    }
  }
  @objc open var Provider: String = "openai"
  @objc open var Model: String = ""
  @objc open var UseProxy: Bool = true

  // MARK: Methods

  @objc open func CreateImage(_ description: String) {
    if !UseProxy {
      directCreateImage(description)
      return
    }
    do {
      try doRequest(configuration: {
        $0.operation = ImageBot_request.OperationType.create
        $0.prompt = description
        $0.size = "\(Size)x\(Size)"
      }) {
        if let error = $2 {
          self.ErrorOccurred($0, (error as? ProxyError)?.message ?? error.localizedDescription)
          return
        }
        guard let response = $1 else {
          return
        }
        do {
          self.ImageCreated(try saveImage(response.image))
        } catch {
          self.ErrorOccurred(kSaveFileError, "\(error)")
        }
      }
    } catch {
      self.ErrorOccurred(kRequestError, "\(error)")
    }
  }

  @objc open func EditImage(_ source: AnyObject, _ description: String) {
    guard let sourceData = loadImageData(source, resize: Int(Size)) else {
      self.ErrorOccurred(kUnableToLoadSourceError, "Unable to load source")
      return
    }
    if !UseProxy {
      directEditImage(sourceData, maskData: nil, prompt: description)
      return
    }
    do {
      try doRequest(configuration: {
        $0.operation = ImageBot_request.OperationType.edit
        $0.prompt = description
        $0.source = sourceData
        $0.size = "\(Size)x\(Size)"
      }, editHandler(_:_:_:))
    } catch {
      self.ErrorOccurred(kRequestError, "\(error)")
    }
  }

  @objc open func EditImageWithMask(_ imageSource: AnyObject, _ maskSource: AnyObject, _ prompt: String) {
    guard let sourceData = loadImageData(imageSource, resize: Int(Size)) else {
      ErrorOccurred(kUnableToLoadSourceError, "Unable to load source")
      return
    }
    guard let maskData = loadMaskData(maskSource) else {
      ErrorOccurred(kUnableToLoadSourceError, "Unable to load mask")
      return
    }
    if !UseProxy {
      directEditImage(sourceData, maskData: maskData, prompt: prompt)
      return
    }
    do {
      try doRequest(configuration: {
        $0.operation = ImageBot_request.OperationType.edit
        $0.prompt = prompt
        $0.source = sourceData
        $0.mask = maskData
        $0.size = "\(Size)x\(Size)"
      }, editHandler(_:_:_:))
    } catch {
      ErrorOccurred(kRequestError, "\(error)")
    }
  }

  // MARK: Events

  @objc open func ErrorOccurred(_ responseCode: Int32, _ responseText: String) {
    DispatchQueue.main.async {
      if !EventDispatcher.dispatchEvent(of: self, called: "ErrorOccurred",
                                        arguments: responseCode as AnyObject,
                                        responseText as AnyObject) {
        self._form?.dispatchErrorOccurredEvent(self, "ErrorOccurred",
            ErrorMessage.ERROR_IMAGEBOT_ERROR, responseCode as AnyObject, responseText as AnyObject)
      }
    }
  }

  @objc open func ImageCreated(_ fileName: String) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "ImageCreated", arguments: fileName as AnyObject)
    }
  }

  @objc open func ImageEdited(_ fileName: String) {
    DispatchQueue.main.async {
      EventDispatcher.dispatchEvent(of: self, called: "ImageEdited", arguments: fileName as AnyObject)
    }
  }

  // MARK: Private implementation

  func loadMaskData(_ source: AnyObject) -> Data? {
    guard let bitmap = loadImage(source) else {
      return nil
    }
    if InvertMask {
      let filter = CIFilter(name: "CIColorMatrix", parameters: [
        "inputImage": bitmap,
        "inputRVector": CIVector(x: 1.0, y: 0.0, z: 0.0, w: 0.0),
        "inputGVector": CIVector(x: 0.0, y: 1.0, z: 0.0, w: 0.0),
        "inputBVector": CIVector(x: 0.0, y: 0.0, z: 1.0, w: 0.0),
        "inputAVector": CIVector(x: 0.0, y: 0.0, z: 0.0, w: -1.0),
        "inputBiasVector": CIVector(x: 0.0, y: 0.0, z: 0.0, w: 1.0)
      ])
      guard let output = filter?.outputImage?.cropped(to: bitmap.extent) else {
        return nil
      }
      let image = UIImage(ciImage: output)
      let format = UIGraphicsImageRendererFormat()
      format.scale = 1.0
      let size = CGSize(width: CGFloat(Size), height: CGFloat(Size))
      let result = UIGraphicsImageRenderer(size: size, format: format).pngData { context in
        image.draw(in: CGRect(origin: .zero, size: size), blendMode: .copy, alpha: 1.0)
      }
      return result
    }
    return loadImageData(source, resize: Int(Size))
  }

  private func editHandler(_ statusCode: Int32, _ response: ImageBot_response?, _ error: Error?) {
    if let error = error {
      self.ErrorOccurred(statusCode, (error as? ProxyError)?.message ?? error.localizedDescription)
    } else if let response = response {
      do {
        self.ImageEdited(try saveImage(response.image))
      } catch {
        self.ErrorOccurred(kSaveFileError, "\(error)")
      }
    }
  }

  private var directProvider: String {
    return Provider.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  }

  private func directOpenAIURLs() -> (create: URL, edit: URL)? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    let trimmed = (service.isEmpty || service.caseInsensitiveCompare("DEFAULT") == .orderedSame ?
        "https://api.openai.com/v1" : service)
        .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    let root: String
    if trimmed.hasSuffix("/images/generations") {
      root = String(trimmed.dropLast("/images/generations".count))
    } else if trimmed.hasSuffix("/images/edits") {
      root = String(trimmed.dropLast("/images/edits".count))
    } else {
      root = trimmed
    }
    guard let create = URL(string: root + "/images/generations"),
          let edit = URL(string: root + "/images/edits") else {
      return nil
    }
    return (create, edit)
  }

  private func directGeminiGenerateURL(model: String) -> URL? {
    let service = ServiceURL.trimmingCharacters(in: .whitespacesAndNewlines)
    if !service.isEmpty && service.caseInsensitiveCompare("DEFAULT") != .orderedSame {
      let trimmed = service.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
      if trimmed.contains(":generateContent") {
        return URL(string: trimmed)
      }
      if let range = trimmed.range(of: "/models/") {
        return URL(string: String(trimmed[..<range.lowerBound]))?
            .appendingPathComponent("models")
            .appendingPathComponent("\(model):generateContent")
      }
      return URL(string: trimmed)?.appendingPathComponent("models")
          .appendingPathComponent("\(model):generateContent")
    }
    return URL(string: "https://generativelanguage.googleapis.com/v1beta/models/\(model):generateContent")
  }

  private func directRequest(_ url: URL, headers: [String: String] = [:], body: Data,
                             completion: @escaping (Int32, Data?, Error?) -> Void) {
    var request = URLRequest(url: url)
    request.httpMethod = "POST"
    request.httpBody = body
    request.timeoutInterval = 120
    headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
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

  private func directSize(_ model: String) -> String {
    if model.lowercased() == "dall-e-2" {
      switch Size {
      case 256, 512, 1024:
        return "\(Size)x\(Size)"
      default:
        return "512x512"
      }
    }
    return Size <= 1024 ? "1024x1024" : "\(Size)x\(Size)"
  }

  private func directCreateImage(_ prompt: String) {
    switch directProvider {
    case "gemini", "google":
      directGeminiImage(prompt, sourceData: nil, maskData: nil, edit: false)
    default:
      guard let urls = directOpenAIURLs() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      let model = Model.isEmpty ? "gpt-image-1" : Model
      var payload: [String: Any] = [
        "model": model,
        "prompt": prompt,
        "size": directSize(model),
        "n": 1
      ]
      if model.lowercased().hasPrefix("dall-e") {
        payload["response_format"] = "b64_json"
      }
      do {
        let body = try JSONSerialization.data(withJSONObject: payload)
        var headers = ["Content-Type": "application/json"]
        if !ApiKey.isEmpty { headers["Authorization"] = "Bearer \(ApiKey)" }
        directRequest(urls.create, headers: headers, body: body) { code, data, error in
          guard error == nil, let data = data else {
            self.directHandleError(code, error)
            return
          }
          self.handleOpenAIImage(data, code: code) { path in
            self.ImageCreated(path)
          }
        }
      } catch {
        ErrorOccurred(kRequestError, "\(error)")
      }
    }
  }

  private func directEditImage(_ sourceData: Data, maskData: Data?, prompt: String) {
    switch directProvider {
    case "gemini", "google":
      directGeminiImage(prompt, sourceData: sourceData, maskData: maskData, edit: true)
    default:
      guard let urls = directOpenAIURLs() else {
        ErrorOccurred(kRequestError, "Unable to parse service URL")
        return
      }
      let model = Model.isEmpty ? "gpt-image-1" : Model
      let boundary = "Boundary-\(UUID().uuidString)"
      var body = Data()
      appendMultipartField("model", value: model, boundary: boundary, to: &body)
      appendMultipartField("prompt", value: prompt, boundary: boundary, to: &body)
      appendMultipartField("size", value: directSize(model), boundary: boundary, to: &body)
      if model.lowercased().hasPrefix("dall-e") {
        appendMultipartField("response_format", value: "b64_json", boundary: boundary, to: &body)
      }
      appendMultipartFile("image", filename: "image.png", data: sourceData,
                          boundary: boundary, to: &body)
      if let maskData = maskData {
        appendMultipartFile("mask", filename: "mask.png", data: maskData,
                            boundary: boundary, to: &body)
      }
      body.append("--\(boundary)--\r\n".data(using: .utf8)!)
      var headers = ["Content-Type": "multipart/form-data; boundary=\(boundary)"]
      if !ApiKey.isEmpty { headers["Authorization"] = "Bearer \(ApiKey)" }
      directRequest(urls.edit, headers: headers, body: body) { code, data, error in
        guard error == nil, let data = data else {
          self.directHandleError(code, error)
          return
        }
        self.handleOpenAIImage(data, code: code) { path in
          self.ImageEdited(path)
        }
      }
    }
  }

  private func appendMultipartField(_ name: String, value: String, boundary: String,
                                    to body: inout Data) {
    body.append("--\(boundary)\r\n".data(using: .utf8)!)
    body.append("Content-Disposition: form-data; name=\"\(name)\"\r\n\r\n".data(using: .utf8)!)
    body.append("\(value)\r\n".data(using: .utf8)!)
  }

  private func appendMultipartFile(_ name: String, filename: String, data: Data,
                                   boundary: String, to body: inout Data) {
    body.append("--\(boundary)\r\n".data(using: .utf8)!)
    body.append("Content-Disposition: form-data; name=\"\(name)\"; filename=\"\(filename)\"\r\n"
                .data(using: .utf8)!)
    body.append("Content-Type: image/png\r\n\r\n".data(using: .utf8)!)
    body.append(data)
    body.append("\r\n".data(using: .utf8)!)
  }

  private func handleOpenAIImage(_ data: Data, code: Int32,
                                 completion: @escaping (String) -> Void) {
    do {
      let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
      guard let image = (json?["data"] as? [[String: Any]])?.first else {
        ErrorOccurred(code, "Invalid image response from service")
        return
      }
      if let encoded = image["b64_json"] as? String, let imageData = Data(base64Encoded: encoded) {
        do {
          completion(try saveImage(imageData))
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
            completion(try saveImage(imageData))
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

  private func directGeminiImage(_ prompt: String, sourceData: Data?, maskData: Data?, edit: Bool) {
    let model = Model.isEmpty ? "gemini-2.5-flash-image" : Model
    guard let endpoint = directGeminiGenerateURL(model: model) else {
      ErrorOccurred(kRequestError, "Unable to parse service URL")
      return
    }
    var promptText = prompt
    if maskData != nil {
      promptText += " Use the provided mask to guide the edit."
    }
    var parts: [[String: Any]] = [["text": promptText]]
    if let sourceData = sourceData {
      parts.append(["inlineData": ["mimeType": "image/png",
                                    "data": sourceData.base64EncodedString()]])
    }
    if let maskData = maskData {
      parts.append(["inlineData": ["mimeType": "image/png",
                                    "data": maskData.base64EncodedString()]])
    }
    let payload: [String: Any] = [
      "contents": [["role": "user", "parts": parts]],
      "generationConfig": ["responseModalities": ["TEXT", "IMAGE"]]
    ]
    do {
      let body = try JSONSerialization.data(withJSONObject: payload)
      var headers = ["Content-Type": "application/json"]
      if !ApiKey.isEmpty { headers["x-goog-api-key"] = ApiKey }
      directRequest(endpoint, headers: headers, body: body) { code, data, error in
        guard error == nil, let data = data else {
          self.directHandleError(code, error)
          return
        }
        do {
          let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
          let candidates = json?["candidates"] as? [[String: Any]]
          let content = candidates?.first?["content"] as? [String: Any]
          let responseParts = content?["parts"] as? [[String: Any]]
          let encoded = responseParts?.compactMap { part -> String? in
            let inline = (part["inlineData"] as? [String: Any]) ??
                (part["inline_data"] as? [String: Any])
            return inline?["data"] as? String
          }.first
          guard let encoded = encoded, let image = Data(base64Encoded: encoded) else {
            self.ErrorOccurred(code, "Image response did not contain image data")
            return
          }
          do {
            let path = try saveImage(image)
            if edit {
              self.ImageEdited(path)
            } else {
              self.ImageCreated(path)
            }
          } catch {
            self.ErrorOccurred(kSaveFileError, "\(error)")
          }
        } catch {
          self.ErrorOccurred(code, "\(error)")
        }
      }
    } catch {
      ErrorOccurred(kRequestError, "\(error)")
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
      ErrorOccurred(kNoResponseError, "No response returned by service")
    }
  }
}

extension ImageBot_request: HasToken {
  public typealias T = ImageBot_token
}

extension ImageBot_response: HasResponse {
  public typealias T = Data

  public var response: Data {
    return self.image
  }
}

extension Canvas {
  var ciImage: CIImage? {
    let uiImage = UIGraphicsImageRenderer(size: self.canvasView.bounds.size).image { context in
      self.canvasView.layer.render(in: context.cgContext)
    }
    return uiImage.ciImage ?? CIImage(image: uiImage)
  }
}

#if DEBUG
extension CIImage {
  func base64png(_ size: CGFloat) -> String {
    let rectSize = CGSize(width: size, height: size)
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1.0
    let result = UIGraphicsImageRenderer(size: rectSize, format: format).pngData { context in
      UIImage(ciImage: self).draw(in: CGRect(origin: .zero, size: rectSize))
    }
    return result.base64EncodedString()
  }
}
#endif


func loadImageData(_ source: AnyObject, resize: Int? = nil,
                   preserveAspectRatio: Bool = false) -> Data? {
  guard let bitmap = loadImage(source) else {
    return nil
  }
  if let resize = resize, resize > 0 {
    let width = bitmap.extent.width
    let height = bitmap.extent.height
    if preserveAspectRatio {
      let maxDim = max(width, height)
      if maxDim > CGFloat(resize) {
        let scale = CGFloat(resize) / maxDim
        let filter = CIFilter(name: "CILanczosScaleTransform")!
        filter.setValue(bitmap, forKey: kCIInputImageKey)
        filter.setValue(scale, forKey: kCIInputScaleKey)
        filter.setValue(1.0, forKey: kCIInputAspectRatioKey)
        if let resizedImage = filter.outputImage {
          return ImageBot.context.pngRepresentation(
              of: resizedImage, format: .ARGB8, colorSpace: ImageBot.sRGB)
        }
      }
    } else {
      let filter = CIFilter(name: "CILanczosScaleTransform")!
      let targetSize = CGSize(width: CGFloat(resize), height: CGFloat(resize))
      let scale = targetSize.height / height
      let aspectRatio = targetSize.width / (width * scale)
      filter.setValue(bitmap, forKey: kCIInputImageKey)
      filter.setValue(scale, forKey: kCIInputScaleKey)
      filter.setValue(aspectRatio, forKey: kCIInputAspectRatioKey)
      if let resizedImage = filter.outputImage {
        return ImageBot.context.pngRepresentation(
            of: resizedImage, format: .ARGB8, colorSpace: ImageBot.sRGB)
      }
    }
  }
  return ImageBot.context.pngRepresentation(of: bitmap, format: .ARGB8, colorSpace: ImageBot.sRGB)
}

func loadImage(_ source: AnyObject) -> CIImage? {
  if let canvas = source as? Canvas {
    return canvas.ciImage
  } else if let image = source as? Image {
    guard let uiImage = (image.view as? UIImageView)?.image else {
      return nil
    }
    return CIImage(image: uiImage)
  } else if let path = source as? String {
    let resolvedPath = AssetManager.shared.pathForExistingFileAsset(path)
    if !resolvedPath.isEmpty, let image = AssetManager.shared.imageFromPath(path: resolvedPath) {
      return CIImage(image: image)
    }
  }
  return nil
}

/**
 * Save the contents of a Data object into a file, by default assumes PNG.
 *
 * - Parameter content: Image data to be written to disk
 * - Parameter ext: The file extension to use. Default: "png"
 * - Returns: String containing a path to the image
 */
func saveImage(_ content: Data, _ ext: String = "png") throws -> String {
  let destination = try FileUtil.getPictureFile(ext)
  let url = URL(fileURLWithPath: destination)
  try content.write(to: url)
  return destination
}
