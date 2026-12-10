package btools.mapaccess;

import java.io.IOException;

/**
 * Validates and normalizes a way description in a single step.
 * Knowledge about the inner structure of the description lives in the implementation.
 */
public interface WayDescriptionValidator {
  /**
   * Reduce the description to the values actually used, check access,
   * and return the canonical (unified) instance.
   *
   * @param description the raw way description
   * @return the reduced and unified description, or null if the way is not accessible
   * @throws IOException if the description cannot be processed
   */
  byte[] validate(byte[] description) throws IOException;
}


