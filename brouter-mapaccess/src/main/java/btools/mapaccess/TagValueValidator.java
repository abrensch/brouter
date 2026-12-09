package btools.mapaccess;

import java.io.IOException;

/**
 * Validates and normalizes a way description in a single step.
 * Knowledge about the inner structure of the description lives in the implementation.
 */
public interface TagValueValidator {
  /**
   * Reduce the description to the tag-values actually used, check access
   * and return the canonical (unified) instance.
   *
   * @param tagValueSet the way description (raw)
   * @return the reduced and unified description, or null if the way is not accessible
   */
  byte[] validate(byte[] tagValueSet) throws IOException;
}

