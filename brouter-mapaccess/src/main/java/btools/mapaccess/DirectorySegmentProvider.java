package btools.mapaccess;

import java.io.File;
import java.io.IOException;

import btools.util.FileRandomAccessInput;
import btools.util.RandomAccessInput;

/**
 * Reads the routing data files from a directory (and an optional secondary directory, see storageconfig.txt)
 */
public final class DirectorySegmentProvider implements SegmentProvider {
  private final File segmentDir;
  private final File secondarySegmentsDir;

  public DirectorySegmentProvider(File segmentDir) {
    this.segmentDir = segmentDir;
    this.secondarySegmentsDir = StorageConfigHelper.getSecondarySegmentDir(segmentDir);
  }

  @Override
  public RandomAccessInput openSegment(String fileName, boolean forceSecondary) throws IOException {
    if (!segmentDir.isDirectory())
      throw new RuntimeException("segment directory " + segmentDir.getAbsolutePath() + " does not exist");

    if (!forceSecondary) {
      File primary = new File(segmentDir, fileName);
      if (primary.exists()) return new FileRandomAccessInput(primary);
    }
    File secondary = new File(secondarySegmentsDir, fileName);
    return secondary.exists() ? new FileRandomAccessInput(secondary) : null;
  }
}
