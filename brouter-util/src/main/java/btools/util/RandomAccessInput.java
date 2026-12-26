package btools.util;

import java.io.Closeable;
import java.io.IOException;

/** Positioned read access to a data file, independent of java.io.File */
public interface RandomAccessInput extends Closeable {
  void readFully(long position, byte[] buffer, int offset, int length) throws IOException;

  long length() throws IOException;
}
