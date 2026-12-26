package btools.mapaccess;

import java.io.IOException;

import btools.util.RandomAccessInput;

/** Access to the rd5 routing data files */
public interface SegmentProvider {
  /**
   * @param fileName       name of the data file, e.g. E5_N45.rd5
   * @param forceSecondary skip the primary location, if the provider supports several
   * @return the opened file, or null if it does not exist
   */
  RandomAccessInput openSegment(String fileName, boolean forceSecondary) throws IOException;
}
