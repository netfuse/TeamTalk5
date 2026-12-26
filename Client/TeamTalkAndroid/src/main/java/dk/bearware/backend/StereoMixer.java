package dk.bearware.backend;

public final class StereoMixer {
    private final double lToL;
    private final double lToR;
    private final double rToL;
    private final double rToR;
    private final boolean isIdentity;

    public StereoMixer(String preset, int panLeftPct, int panRightPct, int gainLeftDb, int gainRightDb) {
        double gL = Math.pow(10.0, gainLeftDb / 20.0);
        double gR = Math.pow(10.0, gainRightDb / 20.0);

        if (MicConfig.PRESET_SWAP.equals(preset)) {
            lToL = 0; lToR = gL;
            rToL = gR; rToR = 0;
        } else if (MicConfig.PRESET_MONO.equals(preset)) {
            lToL = 0.5 * gL; lToR = 0.5 * gL;
            rToL = 0.5 * gR; rToR = 0.5 * gR;
        } else if (MicConfig.PRESET_LEFT_ONLY.equals(preset)) {
            lToL = gL; lToR = gL;
            rToL = 0; rToR = 0;
        } else if (MicConfig.PRESET_RIGHT_ONLY.equals(preset)) {
            lToL = 0; lToR = 0;
            rToL = gR; rToR = gR;
        } else if (MicConfig.PRESET_CUSTOM.equals(preset)) {
            // Equal-power panning: -100 = full left, 0 = center, +100 = full right
            double tL = ((panLeftPct + 100.0) / 200.0) * (Math.PI / 2.0);
            double tR = ((panRightPct + 100.0) / 200.0) * (Math.PI / 2.0);
            lToL = Math.cos(tL) * gL;
            lToR = Math.sin(tL) * gL;
            rToL = Math.cos(tR) * gR;
            rToR = Math.sin(tR) * gR;
        } else {
            lToL = gL; lToR = 0;
            rToL = 0; rToR = gR;
        }

        isIdentity = MicConfig.PRESET_NORMAL.equals(preset)
                && gainLeftDb == 0 && gainRightDb == 0;
    }

    public boolean isIdentity() {
        return isIdentity;
    }

    public void processInPlace(short[] pcmInterleaved, int frames) {
        if (isIdentity) return;
        for (int i = 0; i < frames; i++) {
            double inL = pcmInterleaved[i * 2];
            double inR = pcmInterleaved[i * 2 + 1];
            double outL = inL * lToL + inR * rToL;
            double outR = inL * lToR + inR * rToR;
            pcmInterleaved[i * 2] = clamp16(outL);
            pcmInterleaved[i * 2 + 1] = clamp16(outR);
        }
    }

    private static short clamp16(double v) {
        if (v > 32767.0) return 32767;
        if (v < -32768.0) return -32768;
        return (short) Math.round(v);
    }
}
