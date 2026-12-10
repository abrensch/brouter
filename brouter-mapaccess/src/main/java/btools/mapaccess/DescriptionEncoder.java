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
public final class DescriptionEncoder extends HuffmanEncoder<DescriptionEncoder.DescriptionWrapper> {

  /**
   * DescriptionWrapper wraps a description byte array
   * to provide an object instance with content-based
   * equals/hashCode as needed by the Huffman-Codec
   */
  public static final class DescriptionWrapper {
    final byte[] data;

    DescriptionWrapper(byte[] data) {
      this.data = data;
    }

    @Override
    public boolean equals(Object obj) {
      return obj instanceof DescriptionWrapper w && Arrays.equals(data, w.data );
    }

    @Override
    public int hashCode() {
      return Arrays.hashCode(data);
    }
  }

  @Override
  protected void encodeObjectToStream(DescriptionWrapper description) throws IOException {
    // write byte array bit-aligned to stream, null/empty aware
    byte[] data = description.data;
    bos.encodeUnsignedVarBits(data == null ? 0L : (long) data.length + 1L);
    if (data != null) {
      for (byte b : data) {
        bos.encodeBits(8, b & 0xffL);
      }
    }
  }

  /**
   * Encodes a description (null allowed) as an object of the Huffman alphabet.
   *
   * @param description the description bytes, or null
   * @throws IOException if writing to the underlying stream fails
   */
  public void encodeDescription(byte[] description) throws IOException {
    encodeObject(new DescriptionWrapper(description));
  }
}

