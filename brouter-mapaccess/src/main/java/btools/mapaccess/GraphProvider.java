package btools.mapaccess;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Provides the routing graph from a directory of data files, decoding the tiles
 * lazily on demand and weaving theam into the graph.
 * <p>
 * Instances are not thread-safe. Use {@link #close()} to release the open files.
 *
 * @author ab
 */
public class GraphProvider implements AutoCloseable {
  private final File dataDir;
  private final String fileSuffix;
  private int fileDegrees;
  private int tileSize; // taken from the first opened file

  private final Map<Long, GraphNode> hollowNodes = new HashMap<>(4096);

  private final WayDescriptionValidator wayDescriptionValidator;

  private final Map<String, GraphFile> fileCache = new HashMap<>(4);

  /**
   * @param dataDir               the directory containing the data files
   * @param fileSuffix               the file suffix (e.g. "gd5"); its trailing digits define the extent of a file in degrees
   * @param wayDescriptionValidator  validator deciding which ways are routable and normalizing the way descriptions
   * @throws IllegalArgumentException if no file extent can be derived from the suffix
   * @throws RuntimeException         if the segment directory does not exist
   */
  public GraphProvider(File dataDir, String fileSuffix, WayDescriptionValidator wayDescriptionValidator) {
    this.dataDir = dataDir;
    this.fileSuffix = fileSuffix;
    this.wayDescriptionValidator = wayDescriptionValidator;

    if (!this.dataDir.isDirectory()) {
      throw new RuntimeException("data directory " + dataDir.getAbsolutePath() + " does not exist");
    }
  }

  /**
   * Reset all decoded data (hollow nodes and decoded tiles),
   * keeping the opened files with their headers and tile indexes.
   */
  public void clean() {
    hollowNodes.clear();
    for (GraphFile graphFile : fileCache.values()) {
      if ( graphFile != null ) {
        graphFile.clean();
      }
    }
  }

  /**
   * Decodes the tile covering the given position, if not yet done.
   *
   * @param template        a node providing the position
   * @param failOnNoFile    if true, a missing data file is an error, otherwise it is just reported by the return value
   * @param waypointMatcher optional matcher fed with the geometry of the decoded tile, may be null
   * @return true if the tile is available, false if there is no data file for the position
   * @throws IllegalArgumentException if failOnNoFile is set and the data file does not exist
   * @throws RuntimeException         if the data file cannot be read
   */
  public boolean decodeTileFor(GraphNode template, boolean failOnNoFile, WaypointMatcher waypointMatcher  ) {
    try {
      GraphFile graphFile = fileForPosition(template, failOnNoFile);
      if (graphFile == null) {
        return false;
      }
      graphFile.checkDecodeTile(template, wayDescriptionValidator, waypointMatcher, hollowNodes);
      return true;
    } catch (IOException re) {
      throw new RuntimeException(re.getMessage());
    } catch (RuntimeException re) {
      throw re;
    } catch (Exception e) {
      throw new RuntimeException("error reading datafile " + fileNameFor(template) + ": " + e, e);
    }
  }

  /**
   * make sure the given node is non-hollow,
   * which means it contains not just the id,
   * but also the actual data
   *
   * @return true if the node is decoded, false if there is no data for it (it stays hollow)
   */
  private boolean obtainNonHollowNode(GraphNode node) {
    if (node.isHollow()) {
      decodeTileFor(node, false, null);
    }
    return !node.isHollow();
  }


  /**
   * Make the node and all its link targets non-hollow.
   * Links to targets that cannot be loaded are detached from both ends,
   * so they do not show up in further processing; such targets stay hollow
   * and known, which keeps one object per position.
   * A node that cannot be loaded itself (e.g. a pure crosspoint) is not an error:
   * it becomes a non-hollow "ghost" without links, no longer known to this provider.
   * This is safe as its tile has been decoded, so the position will not be resolved again.
   *
   * @param n the node to expand
   */
  public void expandNode(GraphNode n) {
    if (!obtainNonHollowNode(n)) {
      n.clearHollow();
      hollowNodes.remove(n.getIdFromPos(), n);
      return;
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


  /**
   * Gets the node for the position of the given template, creating a hollow node if it is not yet known.
   * This maintains object identity of nodes that are not yet decoded.
   *
   * @param template a node providing the position
   * @return the known node for that position, or a new hollow node
   */
  public GraphNode getGraphNode(GraphNode template) {
    GraphNode existing = hollowNodes.get(GraphNode.idFromPos(template.iLon, template.iLat));
    if (existing != null) {
      return existing;
    }
    GraphNode graphNode = new GraphNode(template.iLon, template.iLat);
    graphNode.setHollow();
    hollowNodes.put(GraphNode.idFromPos(graphNode.iLon, graphNode.iLat), graphNode);
    return graphNode;
  }

  /**
   * Matches the given waypoints to the nearest accessible links, loading the
   * tiles around each waypoint. The results are stored in the {@link MatchedWaypoint}s.
   * A link is found if at least one of its ends lies in a loaded tile, unless the other
   * end lies in a missing data file (such a link is not routable, see {@link #expandNode}).
   *
   * @param unmatchedWaypoints the waypoints to match
   * @param maxDistance        the maximum distance in meters between a waypoint and its match
   * @param borderTiles        the thickness of the search border in tiles: the tile of the waypoint and
   *                           this many tiles around it in each direction are loaded (0 = waypoint tile only)
   * @param islandNodes        ids of nodes forming islands (not reachable from the network) that
   *                           are ignored for matching, may be null
   * @throws IllegalArgumentException if a waypoint cannot be matched within the data files
   */
  public void matchWaypointsToNodes(List<MatchedWaypoint> unmatchedWaypoints, double maxDistance, int borderTiles, Set<Long> islandNodes) {
    if (borderTiles < 0) {
      throw new IllegalArgumentException("invalid borderTiles: " + borderTiles);
    }
    clean(); // the matcher is only fed while decoding, so start with nothing decoded
    WaypointMatcher waypointMatcher = new WaypointMatcher(unmatchedWaypoints, maxDistance, islandNodes, this::hasDataFileFor);
    for (MatchedWaypoint mwp : unmatchedWaypoints) {
      preloadPosition(mwp.waypoint, borderTiles, waypointMatcher);
    }
    for (MatchedWaypoint mwp : unmatchedWaypoints) {
      if (mwp.crossPoint == null) {
        throw new IllegalArgumentException(mwp.name + "-position not mapped in existing datafile");
      }
    }
  }

  private void preloadPosition(GraphNode n, int borderTiles, WaypointMatcher waypointMatcher) {
    decodeTileFor(n, true, waypointMatcher);
    int d = tileSize; // known from the first opened file
    for (int idxLat = -borderTiles; idxLat <= borderTiles; idxLat++)
      for (int idxLon = -borderTiles; idxLon <= borderTiles; idxLon++) {
        GraphNode nearBy;
        try {
          nearBy = new GraphNode(n.iLon + d * idxLon, n.iLat + d * idxLat);
        } catch (IllegalArgumentException iae) {
          continue; // that's the end of the world
        }
        decodeTileFor(nearBy, false, waypointMatcher );
      }
  }

  /**
   * The extent of a file in degrees, derived from the trailing digits of the suffix ("gd1" = 1, "gd5" = 5, "gd360" = 360).
   * Files are aligned to multiples of this extent (relative to -180/-90).
   *
   * @param suffix the file suffix
   * @return the extent of a file in degrees
   * @throws IllegalArgumentException if no valid extent can be derived from the suffix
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
    if (degrees <= 0 || degrees > 360) {
      throw new IllegalArgumentException("invalid file size in suffix: " + suffix);
    }
    return degrees;
  }

  /**
   * Name (without suffix) of the file that covers the given position (micro-degrees, shifted by 180/90 degrees).
   * Subclasses may override this, but must stay consistent with the file extent given by the suffix.
   *
   * @param iLon the integer longitude
   * @param iLat the integer latitude
   * @return the file name without suffix, e.g. "E5_N45"
   */
  protected String fileNameForPosition(int iLon, int iLat) {
    if ( fileDegrees == 0 ) {
      fileDegrees = degreesFromSuffix(fileSuffix);
    }
    int extent = fileDegrees * 1000000;
    int lonBase = Math.floorDiv(iLon, extent) * fileDegrees - 180;
    int latBase = Math.floorDiv(iLat, extent) * fileDegrees - 90;
    return GraphFile.getBaseName(lonBase, latBase);
  }

  /**
   * Checks whether there is a data file for the position of the given node.
   * The file is opened (header and tile index), so it is cached for later use
   * and a corrupt file is reported right away.
   *
   * @param n a node providing the position
   * @return true if there is a data file for that position
   * @throws RuntimeException if the data file cannot be read
   */
  private boolean hasDataFileFor(GraphNode n) {
    try {
      return fileForPosition(n, false) != null;
    } catch (IOException e) {
      throw new RuntimeException("error reading datafile " + fileNameFor(n) + ": " + e.getMessage(), e);
    }
  }

  private String fileNameFor(GraphNode n) {
    return fileNameForPosition(n.iLon, n.iLat) + "." + fileSuffix;
  }

  private GraphFile fileForPosition(GraphNode template, boolean failOnNoFile ) throws IOException {
    String filenameBase = fileNameForPosition(template.iLon, template.iLat);
    String fileName = filenameBase + "." + fileSuffix;

    GraphFile cached = fileCache.get(filenameBase);
    if (cached != null) {
      return cached;
    }
    File f = new File(dataDir, fileName);
    if (fileCache.containsKey(filenameBase) || !f.exists()) { // already known as missing, or not existing
      if (failOnNoFile) {
        throw new IllegalArgumentException("datafile " + fileName + " not found");
      }
      fileCache.put(filenameBase, null);
      return null;
    }
    GraphFile  graphFile = new GraphFile(f);
    graphFile.openForReading();
    if (tileSize == 0) {
      tileSize = graphFile.getTileSize();
    }
    fileCache.put(filenameBase, graphFile);
    return graphFile;
  }

  /**
   * Closes all opened data files; IO errors on closing are ignored.
   */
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
