package ing.fuyaoskyrocket.keyboard.input.voice;

interface IOfflineEngine {
    String open(String model, String tokens, String cache, String language, boolean itn);
    int resetVad(String file);
    float probability(in float[] samples);
    byte[] decode(in float[] samples);
    long[] memory();
    void release();
}
