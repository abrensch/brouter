package btools.mapaccess;

import btools.statcoding.huffman.HuffmanDecoder;

import java.io.IOException;

/**
 * Decoder for way-/node-descriptions
 * <p>
 * Using the Huffman decoder from the statcoding lib
 * (which is a 2-pass encoder using a static tree)
 */
public final class DescriptionDecoder extends HuffmanDecoder<byte[]> {

  private final WayDescriptionValidator validator;

  /**
   * @param validator validator applied to each decoded description (reduce, check access, unify),
   *                  or null to return the raw descriptions
   */
  public DescriptionDecoder(WayDescriptionValidator validator) {
    this.validator = validator;
  }
  @Override
  protected byte[] decodeObjectFromStream() throws IOException {

    // decode the byte array from the bitstream
    long size = bis.decodeUnsignedVarBits();
    if (size == 0L) {
      return null;
    }
    if (size > 1000000L ) {
      throw new RuntimeException( "unexcpected description size: " + size );
    }
    byte[] res = new byte[(int) (size - 1L)];
    for (int i = 0; i < res.length; i++) {
      res[i] = (byte) bis.decodeBits(8);
    }

    // reduce, check access and unify in one step
    return validator == null ? res : validator.validate(res);
  }
}

