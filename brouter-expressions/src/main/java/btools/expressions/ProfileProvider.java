package btools.expressions;

import java.io.IOException;
import java.io.InputStream;

/**
 * Access to routing profiles and the lookup table.
 * Implementations need equals/hashCode if they are not used as singleton, as they are part of the profile cache key.
 */
public interface ProfileProvider {
  String LOOKUPS = "lookups.dat";

  /** @return a new stream on the given file, or null if it does not exist */
  InputStream open(String fileName) throws IOException;

  /** @return modification timestamp, used to invalidate the profile cache */
  long lastModified(String fileName);
}
