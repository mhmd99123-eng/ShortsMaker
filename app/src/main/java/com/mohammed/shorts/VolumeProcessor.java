package com.mohammed.shorts;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;

/** Makes 16-bit sound quieter, whatever its number of channels. */
@UnstableApi
final class VolumeProcessor extends BaseAudioProcessor {
  private final float volume;

  VolumeProcessor(float volume) {
    this.volume = Math.max(0, Math.min(1, volume));
  }

  @Override
  protected AudioFormat onConfigure(AudioFormat input) throws UnhandledAudioFormatException {
    if (input.encoding != C.ENCODING_PCM_16BIT) throw new UnhandledAudioFormatException(input);
    return input;
  }

  @Override
  public void queueInput(ByteBuffer input) {
    int size = input.remaining();
    if (size == 0) return;
    ByteBuffer out = replaceOutputBuffer(size);
    while (input.remaining() >= 2) out.putShort((short) Math.round(input.getShort() * volume));
    out.flip();
  }
}
