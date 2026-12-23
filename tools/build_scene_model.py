"""Build the bundled classifier with onnx, onnxruntime, numpy and tokenizers==0.22.2."""
import hashlib
import tempfile
import urllib.request
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from tokenizers import Tokenizer

SOURCE = ("https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/"
          "resolve/9463a9c508a344c837ffefe9d724f3827bf2dc79/")
ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def fetch(folder, name, digest):
    path = folder / Path(name).name
    urllib.request.urlretrieve(SOURCE + name, path)
    if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
        raise ValueError(name)
    return str(path)


def build(folder):
    model = fetch(folder, "onnx/model_int8.onnx", "844d1a46ab18acf50c989e541b12fe3b6dc7f8d6004725b4e992d142788e0600")
    tokenizer = Tokenizer.from_file(fetch(folder, "tokenizer.json", "6d9109cc838977f3ca94a379eec36aecc7c807e1785cd729660ca2fc0171fb35"))
    tokenizer.enable_padding()
    rows = (ASSETS / "scenes.tsv").read_text(encoding="utf-8").splitlines()
    prompts = [row.split("\t")[1] for row in rows]
    session = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    vectors = []
    for prefix in ("a photo of ", "a video frame of ", ""):
        tokens = tokenizer.encode_batch([prefix + p for p in prompts])
        vectors.append(session.run(["text_embeds"], {
            "input_ids": np.array([t.ids for t in tokens], dtype=np.int64),
            "attention_mask": np.array([t.attention_mask for t in tokens], dtype=np.int64),
            "pixel_values": np.zeros((1, 3, 224, 224), dtype=np.float32),
        })[0])
    labels = np.mean(vectors, axis=0)
    labels /= np.linalg.norm(labels, axis=1, keepdims=True)
    # Only ship the image encoder and a small, fixed matrix of normalized text embeddings.
    vision = str(folder / "visual.onnx")
    onnx.utils.extract_model(model, vision, ["pixel_values"], ["image_embeds"], infer_shapes=False)
    network = onnx.load(vision)
    graph = network.graph
    # Android ORT lacks ConvInteger. Dequantize only the patch projection weights
    # and keep the larger attention and MLP matrices quantized.
    conv = next(n for n in graph.node if n.op_type == "ConvInteger")
    attrs = {a.name: onnx.helper.get_attribute_value(a) for a in conv.attribute}
    block = "vision_model/embeddings/patch_embedding/"
    weights = "vision_model.embeddings.patch_embedding.weight"
    nodes = [n for n in graph.node if block not in n.name and n.name != "pixel_values_QuantizeLinear"]
    del graph.node[:]
    graph.node.extend([
        onnx.helper.make_node("DequantizeLinear", [weights + suffix for suffix in
                              ("_quantized", "_scale", "_zero_point")], [weights]),
        onnx.helper.make_node("Conv", ["pixel_values", weights], ["/" + block + "Conv_output_0"], **attrs),
        *nodes,
    ])
    graph.initializer.append(onnx.numpy_helper.from_array(labels.T.copy(), "labels"))
    graph.node.append(onnx.helper.make_node("MatMul", ["image_embeds", "labels"], ["scores"]))
    graph.output[0].CopyFrom(onnx.helper.make_tensor_value_info("scores", onnx.TensorProto.FLOAT, [1, len(rows)]))
    onnx.checker.check_model(network)
    onnx.save(network, ASSETS / "scenes.onnx")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        build(Path(tmp))
