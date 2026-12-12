package btools.mapaccess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Waypoint matching on links that reach beyond the tiles loaded around a waypoint
 * (tile size here: 5 degrees / 160 = 31250 micro-degrees, 1 border tile).
 */
public class LongLinkMatchingTest {

  @Rule
  public TemporaryFolder tmpDir = new TemporaryFolder();

  private static final byte[] WAY = new byte[] { 1 };

  private static GraphNode node(int lon, int lat) {
    return new GraphNode(180000000 + lon, 90000000 + lat);
  }

  private static MatchedWaypoint waypoint(String name, int lon, int lat) {
    MatchedWaypoint mwp = new MatchedWaypoint();
    mwp.waypoint = node(lon, lat);
    mwp.name = name;
    return mwp;
  }

  /**
   * A long link A-B and a short decoy C-D farther away from the waypoint.
   * A is in a neighbour tile of the waypoint (loaded), B is 6 tiles away (not loaded).
   */
  private GraphProvider longLinkProvider() throws IOException {
    GraphNode a = node(70000, 1000);
    GraphNode b = node(300000, 1000);
    a.createLink(WAY, b);
    GraphNode c = node(105000, 4000);
    GraphNode d = node(115000, 4000);
    c.createLink(WAY, d);

    File dataDir = tmpDir.newFolder("data");
    new GraphFile(new File(dataDir, "E0_N0.gd5")).createWithNodes(List.of(a, b, c, d), 180000000, 90000000, 5, 160);
    return new GraphProvider(dataDir, "gd5", null);
  }

  @Test
  public void matchesLongLinkWithOneEndInLoadedTiles() throws IOException {
    try (GraphProvider graphProvider = longLinkProvider()) {
      MatchedWaypoint wp = waypoint("wp", 110000, 1500);
      graphProvider.matchWaypointsToNodes(List.of(wp), 1000., 1, null);

      assertSamePositions(node(70000, 1000), node(300000, 1000), wp.node1, wp.node2);
      assertNear(node(110000, 1000), wp.crossPoint);
    }
  }

  @Test
  public void routesAlongLongLinkWithUnloadedEnd() throws IOException {
    try (GraphProvider graphProvider = longLinkProvider()) {
      MatchedWaypoint wpS = waypoint("start", 110000, 1500);
      MatchedWaypoint wpE = waypoint("end", 200000, 1500);
      graphProvider.matchWaypointsToNodes(List.of(wpS, wpE), 1000., 1, null);

      // B's tile is not loaded by the matching, the inserter has to load it
      List<GraphNode> route = new SimpleDijkstra(graphProvider, wpS, wpE).getRoute();
      assertEquals(2, route.size());
      assertNear(node(110000, 1000), route.get(0));
      assertNear(node(200000, 1000), route.get(1));
    }
  }

  @Test
  public void ignoresLinkIntoMissingFile() throws IOException {
    // A-B leads into the (missing) file W5_N0, so it is not routable
    GraphNode a = node(20000, 1000);
    GraphNode b = node(-200000, 1000);
    a.createLink(WAY, b);
    GraphNode c = node(1000, 4000);
    GraphNode d = node(15000, 4000);
    c.createLink(WAY, d);

    File dataDir = tmpDir.newFolder("data-missing");
    new GraphFile(new File(dataDir, "E0_N0.gd5")).createWithNodes(List.of(a, c, d), 180000000, 90000000, 5, 160);

    try (GraphProvider graphProvider = new GraphProvider(dataDir, "gd5", null)) {
      MatchedWaypoint wp = waypoint("wp", 5000, 1500);
      graphProvider.matchWaypointsToNodes(List.of(wp), 1000., 1, null);

      assertSamePositions(c, d, wp.node1, wp.node2);
    }
  }

  private static void assertSamePositions(GraphNode e1, GraphNode e2, GraphNode n1, GraphNode n2) {
    long e1Id = e1.getIdFromPos();
    long e2Id = e2.getIdFromPos();
    long n1Id = n1.getIdFromPos();
    long n2Id = n2.getIdFromPos();
    assertTrue("matched " + n1 + "-" + n2 + ", expected " + e1 + "-" + e2,
      (n1Id == e1Id && n2Id == e2Id) || (n1Id == e2Id && n2Id == e1Id));
  }

  // the crosspoint calculation may be off by one micro-degree
  private static void assertNear(GraphNode expected, GraphNode actual) {
    assertTrue("expected " + expected + ", got " + actual,
      Math.abs(expected.iLon - actual.iLon) <= 1 && Math.abs(expected.iLat - actual.iLat) <= 1);
  }
}
