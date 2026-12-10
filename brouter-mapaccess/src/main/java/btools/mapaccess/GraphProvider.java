/**
 * Efficient cache or osmnodes
 *
 * @author ab
 */
package btools.mapaccess;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;


public class GraphProvider implements AutoCloseable {
  private final File segmentDir;
  private final String fileSuffix;
  private final int fileDegrees;
  private int tileSize; // taken from the first opened file

  private final Map<Long, GraphNode> hollowNodes = new HashMap<>(4096);

  private final WayDescriptionValidator wayDescriptionValidator;

  private String currentFileName;

  private final Map<String, GraphFile> fileCache = new HashMap<>(4);

  public GraphProvider(File segmentDir, String fileSuffix, WayDescriptionValidator wayDescriptionValidator) {
    this.segmentDir = segmentDir;
    this.fileSuffix = fileSuffix;
    this.fileDegrees = degreesFromSuffix(fileSuffix);
    this.wayDescriptionValidator = wayDescriptionValidator;

    if (!this.segmentDir.isDirectory()) {
      throw new RuntimeException("segment directory " + segmentDir.getAbsolutePath() + " does not exist");
    }
  }

  /**
   * Reset all decoded data (hollow nodes and decoded tiles),
   * keeping the opened files with their headers and tile indexes.
   */
  public void clean() {
    hollowNodes.clear();
    for (GraphFile osmf : fileCache.values()) {
      if ( osmf != null ) {
        osmf.clean();
      }
    }
  }

  public boolean decodeSegmentFor(GraphNode template, boolean failOnNoFile, WaypointMatcher waypointMatcher  ) {
    try {
      GraphFile osmf = fileForSegment(template, failOnNoFile);
      if (osmf == null) {
        return false;
      }
      osmf.checkDecodeTile(template, wayDescriptionValidator, waypointMatcher, hollowNodes);
      return true;
    } catch (IOException re) {
      throw new RuntimeException(re.getMessage());
    } catch (RuntimeException re) {
      throw re;
    } catch (Exception e) {
      throw new RuntimeException("error reading datafile " + currentFileName + ": " + e, e);
    }
  }

  /**
   * make sure the given node is non-hollow,
   * which means it contains not just the id,
   * but also the actual data
   *
   * @return true if successfull, false if node is still hollow
   */
  private boolean obtainNonHollowNode(GraphNode node) {
    if (node.isHollow()) {
      if ( !decodeSegmentFor(node, false, null) ) {
        return false;
      }
      if (node.isHollow()) {
        throw new RuntimeException("node must not be hollow after decoding available micro-tile");
      }
    }
    return true;
  }


  /**
   * Make the node and all its link targets non-hollow.
   * Links to targets that cannot be loaded are detached from both ends,
   * so they do not show up in further processing.
   *
   * @throws RuntimeException if the node itself cannot be loaded
   */
  public void expandNode(GraphNode n) {
    if (!obtainNonHollowNode(n)) {
      throw new RuntimeException("Failed to obtain non-hollow node " + n);
    }
    GraphLink link = n.firstLink;
    while (link != null) {
      GraphLink next = link.getNext(n); // fetch before unlinking
      GraphNode target = link.getTarget(n);
      if (!obtainNonHollowNode(target)) {
        n.unlinkLink(link);
        target.unlinkLink(link);
      }
      link = next;
    }
  }


  public GraphNode getGraphNode(GraphNode template) {
    GraphNode existing = hollowNodes.get(GraphNode.idFromPos(template.iLon, template.iLat));
    if (existing != null) {
      return existing;
    }
    GraphNode graphNode = new GraphNode(template.iLon, template.iLat);
    graphNode.setBits(GraphNode.HOLLOW_BIT);
    hollowNodes.put(GraphNode.idFromPos(graphNode.iLon, graphNode.iLat), graphNode);
    return graphNode;
  }

  public void matchWaypointsToNodes(List<MatchedWaypoint> unmatchedWaypoints, double maxDistance, Set<Long> islandNodes) {
    WaypointMatcher waypointMatcher = new WaypointMatcher(unmatchedWaypoints, maxDistance, islandNodes);
    for (MatchedWaypoint mwp : unmatchedWaypoints) {
      preloadPosition(mwp.waypoint, waypointMatcher);
    }
    for (MatchedWaypoint mwp : unmatchedWaypoints) {
      if (mwp.crossPoint == null) {
        throw new IllegalArgumentException(mwp.name + "-position not mapped in existing datafile");
      }
    }
  }

  private void preloadPosition(GraphNode n, WaypointMatcher waypointMatcher) {
    decodeSegmentFor(n, true, waypointMatcher);
    int d = tileSize; // known from the first opened file
    for (int idxLat = -1; idxLat <= 1; idxLat++)
      for (int idxLon = -1; idxLon <= 1; idxLon++) {
        GraphNode nearBy;
        try {
          nearBy = new GraphNode(n.iLon + d * idxLon, n.iLat + d * idxLat);
        } catch (IllegalArgumentException iae) {
          continue; // that's the end of the world
        }
        decodeSegmentFor(nearBy, false, waypointMatcher );
      }
  }

  /**
   * The extent of a file in degrees, derived from the trailing digits of the suffix ("gd1" = 1, "gd5" = 5, "gd360" = 360).
   * Files are aligned to multiples of this extent (relative to -180/-90).
   */
  static int degreesFromSuffix(String suffix) {
    int end = suffix.length();
    int start = end;
    while (start > 0 && Character.isDigit(suffix.charAt(start - 1))) {
      start--;
    }
    if (start == end) {
      throw new IllegalArgumentException("cannot derive file size from suffix: " + suffix);
    }
    int degrees = Integer.parseInt(suffix.substring(start));
    if (degrees <= 0 || degrees > 2000) {
      throw new IllegalArgumentException("invalid file size in suffix: " + suffix);
    }
    return degrees;
  }

  /**
   * Name (without suffix) of the file that covers the given position (micro-degrees, shifted by 180/90 degrees).
   * Subclasses may override this, but must stay consistent with the file extent given by the suffix.
   */
  protected String fileNameForPosition(int iLon, int iLat) {
    int extent = fileDegrees * 1000000;
    int lonBase = Math.floorDiv(iLon, extent) * fileDegrees - 180;
    int latBase = Math.floorDiv(iLat, extent) * fileDegrees - 90;
    return GraphFile.getBaseName(lonBase, latBase);
  }

  private GraphFile fileForSegment(GraphNode template, boolean failOnNoFile ) throws Exception {
    String filenameBase = fileNameForPosition(template.iLon, template.iLat);

    currentFileName = filenameBase + "." + fileSuffix;
    if (fileCache.containsKey(filenameBase)) {
      return fileCache.get(filenameBase);
    }
    File f = new File(segmentDir, currentFileName);
    if (!f.exists()) {
      if (failOnNoFile) {
        throw new IllegalArgumentException("datafile " + currentFileName + " not found");
      }
      fileCache.put(filenameBase, null);
      return null;
    }
    GraphFile  osmf = new GraphFile(f);
    osmf.openForReading();
    if (tileSize == 0) {
      tileSize = osmf.getTileSize();
    }
    fileCache.put(filenameBase, osmf);
    return osmf;
  }

  @Override
  public void close() {
    for (GraphFile f : fileCache.values()) {
      try {
        if (f != null)
          f.close();
      } catch (IOException ioe) {
        // ignore
      }
    }
  }
}

