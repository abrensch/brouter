package btools.util;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Default implementation based on a regular file
 */
public final class FileRandomAccessInput implements RandomAccessInput {
  private final RandomAccessFile ra;

  public FileRandomAccessInput(File file) throws IOException {
    ra = new RandomAccessFile(file, "r");
  }

  @Override
  public void readFully(long position, byte[] buffer, int offset, int length) throws IOException {
    ra.seek(position);
    ra.readFully(buffer, offset, length);
  }

  @Override
  public long length() throws IOException {
    return ra.length();
  }

  @Override
  public void close() throws IOException {
    ra.close();
  }
}
