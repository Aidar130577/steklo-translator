package kz.translator.probe;

import android.content.res.AssetManager;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class OpusTranslator implements AutoCloseable {
    private static final int MAX_OUTPUT_TOKENS = 180;
    private static final String PAST_PREFIX = "past_key_values.";
    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession encoder;
    private final OrtSession decoder;
    private final OpusTokenizer tokenizer;
    private final List<String> caches;

    OpusTranslator(AssetManager assets, String pair, File encoderFile, File decoderFile)
            throws IOException, JSONException, OrtException {
        tokenizer = new OpusTokenizer(assets, pair);
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            options.setInterOpNumThreads(1);
            encoder = environment.createSession(encoderFile.getAbsolutePath(), options);
            try {
                decoder = environment.createSession(decoderFile.getAbsolutePath(), options);
            } catch (OrtException | RuntimeException e) {
                encoder.close();
                throw e;
            }
        }
        caches = decoder.getInputNames().stream().filter(name -> name.startsWith(PAST_PREFIX))
                .collect(java.util.stream.Collectors.toList());
    }

    String translate(String text, BooleanSupplier cancelled)
            throws OrtException {
        long[] ids = tokenizer.encode(text);
        long[] mask = new long[ids.length];
        Arrays.fill(mask, 1L);
        try (OnnxTensor input = OnnxTensor.createTensor(environment, new long[][]{ids});
             OnnxTensor attention = OnnxTensor.createTensor(environment, new long[][]{mask});
             OrtSession.Result encoded = encoder.run(encoderInputs(input, attention));
             OnnxTensor empty = OnnxTensor.createTensor(environment,
                     ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder()).asFloatBuffer(),
                     new long[]{1, 8, 0, 64})) {
            Map<String, OnnxTensor> values = new HashMap<>();
            values.put("encoder_attention_mask", attention);
            values.put("encoder_hidden_states", (OnnxTensor) encoded.get(0));
            for (String name : caches) values.put(name, empty);
            try (OrtSession.Result first = step(tokenizer.pad, false, values)) {
                return generate(first, values, cancelled);
            }
        }
    }

    private static Map<String, OnnxTensor> encoderInputs(OnnxTensor input, OnnxTensor mask) {
        Map<String, OnnxTensor> values = new HashMap<>();
        values.put("input_ids", input);
        values.put("attention_mask", mask);
        return values;
    }

    private String generate(OrtSession.Result first, Map<String, OnnxTensor> values,
                            BooleanSupplier cancelled) throws OrtException {

        OrtSession.Result current = first;
        ArrayList<Integer> ids = new ArrayList<>();
        try {
            for (int i = 0; i < MAX_OUTPUT_TOKENS && !cancelled.getAsBoolean(); i++) {
                FloatBuffer logits = ((OnnxTensor) current.get("logits")
                        .orElseThrow(() -> new IllegalStateException("ONNX logits missing"))).getFloatBuffer();
                int token = tokenizer.end;
                for (int index = 0; index < logits.limit(); index++) {
                    if (index != tokenizer.pad && logits.get(index) > logits.get(token)) token = index;
                }
                if (token == tokenizer.end) return tokenizer.decode(ids);
                ids.add(token);
                for (String name : caches) {
                    OrtSession.Result owner = name.contains(".encoder.") ? first : current;
                    String output = "present." + name.substring(PAST_PREFIX.length());
                    values.put(name, (OnnxTensor) owner.get(output)
                            .orElseThrow(() -> new IllegalStateException("ONNX cache missing")));
                }
                OrtSession.Result next = step(token, true, values);
                if (current != first) current.close();
                current = next;
            }
            return null;
        } finally {
            if (current != first) current.close();
        }
    }

    private OrtSession.Result step(int token, boolean cached, Map<String, OnnxTensor> values)
            throws OrtException {
        try (OnnxTensor input = OnnxTensor.createTensor(environment, new long[][]{{token}});
             OnnxTensor useCache = OnnxTensor.createTensor(environment, new boolean[]{cached})) {
            values.put("input_ids", input);
            values.put("use_cache_branch", useCache);
            return decoder.run(values);
        }
    }

    @Override
    public void close() throws OrtException {
        try {
            decoder.close();
        } finally {
            encoder.close();
        }
    }
}
