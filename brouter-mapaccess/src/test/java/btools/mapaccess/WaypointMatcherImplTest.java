package btools.mapaccess;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * A reverse link only tells that the geometry of a way is stored in the cell of its target node.
 * If the straight line between the nodes passes near a waypoint, that cell has to be loaded (#1012).
 * Around lat 50 one micro degree is about 0.11 m north and 0.07 m east.
 */
public class WaypointMatcherImplTest {
  private static final int LON = 188700000;
  private static final int LAT = 140000000;

  private WaypointMatcherImpl matcher(double maxDistance) {
    MatchedWaypoint mwp = new MatchedWaypoint();
    mwp.waypoint = new OsmNode(LON, LAT);
    mwp.name = "wp";
    List<MatchedWaypoint> list = new ArrayList<>();
    list.add(mwp);
    return new WaypointMatcherImpl(list, maxDistance, new OsmNodePairSet(10));
  }

  @Test
  public void hintsCellOfLinkPassingNearWaypoint() {
    WaypointMatcherImpl m = matcher(250);
    // line about 100 m north of the waypoint
    m.reverseLink(LON - 10000, LAT + 900, LON + 10000, LAT + 900);

    List<int[]> cells = m.pollHintedCells();
    assertEquals(1, cells.size());
    assertEquals(LON + 10000, cells.get(0)[0]);
    assertEquals(LAT + 900, cells.get(0)[1]);
    assertTrue("polling must empty the list", m.pollHintedCells().isEmpty());
  }

  @Test
  public void ignoresLinkFarFromWaypoint() {
    WaypointMatcherImpl m = matcher(250);
    // line about 1 km north of the waypoint
    m.reverseLink(LON - 10000, LAT + 9000, LON + 10000, LAT + 9000);

    assertTrue(m.pollHintedCells().isEmpty());
  }

  @Test
  public void usesDistanceToSegmentNotToExtendedLine() {
    WaypointMatcherImpl m = matcher(250);
    // the line would run through the waypoint, but the segment ends about 700 m east of it
    m.reverseLink(LON + 10000, LAT, LON + 20000, LAT);

    assertTrue(m.pollHintedCells().isEmpty());
  }

  @Test
  public void hintsEachCellOnlyOnce() {
    WaypointMatcherImpl m = matcher(250);
    m.reverseLink(LON - 10000, LAT + 900, LON + 10000, LAT + 900);
    // another link ending in the same cell
    m.reverseLink(LON - 8000, LAT + 1000, LON + 12000, LAT + 1000);
    assertEquals(1, m.pollHintedCells().size());

    // asking again after polling does not give the cell a second time
    m.reverseLink(LON - 10000, LAT + 900, LON + 10000, LAT + 900);
    assertTrue(m.pollHintedCells().isEmpty());
  }

  @Test
  public void noHintsWithDynamicRange() {
    // a negative distance means dynamic range, where cells are always (re-)loaded anyway
    WaypointMatcherImpl m = matcher(-60000);
    m.reverseLink(LON - 10000, LAT + 900, LON + 10000, LAT + 900);

    assertTrue(m.pollHintedCells().isEmpty());
  }

  @Test
  public void limitsNumberOfHintedCells() {
    WaypointMatcherImpl m = matcher(250);
    int cellSize = 1000000 / 32;
    for (int i = 0; i < 100; i++) {
      // every link ends in another cell, all pass the waypoint at about 100 m
      m.reverseLink(LON - 10000, LAT + 900, LON + (i + 1) * cellSize, LAT + 900);
    }
    assertTrue(m.pollHintedCells().size() <= 32);
  }
}
