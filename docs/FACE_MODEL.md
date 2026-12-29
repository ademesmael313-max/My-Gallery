# On-device face model gate

Phase 8 does **not** bundle a face-recognition weights file. ML Kit performs on-device face
detection, but TensorFlow Lite inference remains disabled until a reviewed TFLite artifact and its
provenance certificate are installed through the People screen.

## Reviewed source candidate

- Repository: `fal/AuraFace-v1` on Hugging Face
- Pinned revision: `af6d057c9b0ec4071d4c49c80e3539258798b609`
- Recognition artifact: `glintr100.onnx`
- Published ONNX SHA-256:
  `a7933ea5330113b01c9b60351d8f4c33003f145d8470ac5f0e52ee2effe25c60`
- Source license: Apache-2.0 (`LICENSE.md`)

The model card says the model was trained on commercially available data, but it does not identify
the actual training datasets. That provenance question must be resolved before inference. The
Intel `face-reidentification-retail-0095` candidate and the older MobileFaceNet candidate are not
cleared by this document and must not be substituted. Other assets in the AuraFace repository are
InsightFace assets and are not reused under AuraFace's license.

## Conversion contract

The conversion must be performed or independently reviewed and attributed. The accepted interpreter
contract is:

- input: `float32[1,112,112,3]`, NHWC, RGB;
- preprocessing: `(pixel - 127.5) / 127.5` for each channel;
- output: `float32[1,512]`, followed by L2 normalization in the app;
- five-point aligned 112×112 crops from ML Kit landmarks.

Third-party TFLite conversions are not automatically trusted. A conversion must identify its
converter, source artifact, conversion license, preprocessing, and output checksum. Do not reuse
`scrfd_10g_bnkps.onnx`, `2d106det.onnx`, `1k3d68.onnx`, or `genderage.onnx` from the AuraFace
package.

## Certificate

The People screen asks for two local files: the TFLite artifact and a JSON certificate. The app
reads them only through `ContentResolver`, copies the model into app-private storage, checks the
TFLite flatbuffer header, and verifies SHA-256 before creating an interpreter. New installations use
an immutable checksum-named model file and atomically replace the small provenance document; an
interrupted or rejected candidate therefore does not delete the previous valid model. It makes no
model or face-data network request.

A certificate has this shape (replace every placeholder only after review):

```json
{
  "format": "auraface-v1-tflite-v1",
  "source": "https://huggingface.co/fal/AuraFace-v1",
  "sourceRevision": "af6d057c9b0ec4071d4c49c80e3539258798b609",
  "sourceArtifact": "glintr100.onnx",
  "sourceSha256": "a7933ea5330113b01c9b60351d8f4c33003f145d8470ac5f0e52ee2effe25c60",
  "license": "Apache-2.0",
  "conversionLicense": "Apache-2.0",
  "trainingData": "Name the actual datasets and their licenses here",
  "conversion": "Describe the conversion and validation performed",
  "convertedBy": "Name or organization",
  "inputLayout": "NHWC",
  "colorOrder": "RGB",
  "normalization": "(pixel - 127.5) / 127.5",
  "outputShape": "[1,512]",
  "sha256": "64-lowercase-hex-characters-for-the-TFLite-file"
}
```

The certificate is an attestation for review, not a legal clearance or a cryptographic signature.
A maintainer must review the actual training-data and conversion evidence before relying on it.
If any field, checksum, tensor contract, or provenance requirement is missing, the app rejects the
new artifact. With no previous valid installation, `modelReady` remains false; if a previous valid
installation exists, it remains usable and ready.
