package btools.expressions;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Reads routing profiles and the lookup table from a directory
 */
public final class DirectoryProfileProvider implements ProfileProvider {
  private final File profileDir;

  public DirectoryProfileProvider(File profileDir) {
    this.profileDir = profileDir;
  }

  @Override
  public InputStream open(String fileName) throws IOException {
    File f = new File(profileDir, fileName);
    return f.exists() ? new FileInputStream(f) : null;
  }

  @Override
  public long lastModified(String fileName) {
    return new File(profileDir, fileName).lastModified();
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof DirectoryProfileProvider && Objects.equals(profileDir, ((DirectoryProfileProvider) o).profileDir);
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(profileDir);
  }
}
