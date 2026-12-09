package btools.mapaccess;

import btools.statcoding.huffman.HuffmanEncoder;

import java.io.IOException;
import java.util.Arrays;

/**
 * Encoder for way-/node-descriptions
 * <p>
 * Using the Huffman encoder from the statcoding lib
 * (which is a 2-pass encoder using a static tree)
 */
public final class TagValueEncoder extends HuffmanEncoder<TagValueEncoder.TagValueWrapper> {

  /**
   * TagValueWrapper wraps a description bitmap
   * to provide an object instance with content-based
   * equals/hashCode as needed by the Huffman-Codec
   */
  public static final class TagValueWrapper {
    final byte[] data;

    TagValueWrapper(byte[] data) {
      this.data = data;
    }

    @Override
    public boolean equals(Object obj) {
      return obj instanceof TagValueWrapper w && Arrays.equals(data, w.data );
    }

    @Override
    public int hashCode() {
      return Arrays.hashCode(data);
    }
  }

  @Override
  protected void encodeObjectToStream(TagValueWrapper tagValues) throws IOException {
    // write byte array bit-aligned to stream, null/empty aware
    byte[] data = tagValues.data;
    bos.encodeUnsignedVarBits(data == null ? 0L : (long) data.length + 1L);
    if (data != null) {
      for (byte b : data) {
        bos.encodeBits(8, b & 0xffL);
      }
    }
  }

  public void encodeTagValues( byte[] tagValues ) throws IOException {
    encodeObject(new TagValueWrapper(tagValues));
  }
}
