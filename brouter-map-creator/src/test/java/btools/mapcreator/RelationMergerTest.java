package btools.mapcreator;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;

import btools.expressions.BExpressionContextWay;
import btools.expressions.BExpressionMetaData;

public class RelationMergerTest {
  private static final long WAY_ID = 1234;

  @Rule
  public TemporaryFolder temporaryFolder = new TemporaryFolder();

  private File profileDir;
  private BExpressionContextWay expctxWay;

  @Before
  public void readLookups() {
    File workingDir = new File(this.getClass().getResource("/dreieich.pbf").getFile()).getParentFile();
    profileDir = new File(workingDir, "/../../../../misc/profiles2");
    BExpressionMetaData meta = new BExpressionMetaData();
    expctxWay = new BExpressionContextWay(meta);
    meta.readMetaData(new File(profileDir, "lookups.dat"));
  }

  @Test
  public void singleValues() throws Exception {
    assertRouteTags("route_bicycle_rcn=yes", relation("bicycle", "rcn"));
    assertRouteTags("route_bicycle_rcn=proposed", relation("bicycle", "rcn", "proposed", ""));
    assertRouteTags("route_foot_=yes", relation("foot", ""));
    assertRouteTags("", relation("foot", "rcn"));
    assertRouteTags("", relation("bicycle_road", "rcn"));
    assertRouteTags("route_bicycle_ncn=yes route_bicycle_rcn=yes", relation("bicycle", "rcn"), relation("bicycle", "ncn"));
  }

  @Test
  public void listsMatchSeparateRelations() throws Exception {
    String expected = "route_bicycle_rcn=yes route_foot_rwn=yes";
    assertRouteTags(expected, relation("bicycle", "rcn"), relation("foot", "rwn"));
    assertRouteTags(expected, relation("bicycle;foot", "rcn;rwn"));
    assertRouteTags(expected, relation("foot;bicycle", "rcn;rwn"));
    assertRouteTags(expected, relation(" foot ; bicycle;;foot;horse;bicycle_road", "; rwn;rcn ;rcn;lhn"));

    assertRouteTags("route_bicycle_rcn=yes", relation("bicycle", "rcn;rwn"));
    assertRouteTags("route_bicycle_ncn=yes route_bicycle_lcn=yes route_hiking_lwn=yes", relation("hiking;bicycle", "lcn;lwn;ncn"));
  }

  @Test
  public void listsWithoutNetworkForARoute() throws Exception {
    String expected = "route_hiking_lwn=yes route_mtb_=yes";
    assertRouteTags(expected, relation("hiking", "lwn"), relation("mtb", ""));
    assertRouteTags(expected, relation("hiking;mtb", "lwn"));

    assertRouteTags("route_bicycle_=yes route_foot_=yes", relation("bicycle;foot;", ""));
    assertRouteTags("route_bicycle_=yes", relation("bicycle", ";"));

    // networks of routes that are not in the lookups
    assertRouteTags("route_hiking_=yes", relation("hiking;horse", "lhn"));
    assertRouteTags("route_hiking_=yes", relation("hiking;canoe", "lpn"));
    assertRouteTags("route_bicycle_=yes", relation("bicycle;walking;running;nordic_walking", "lwn"));
    assertRouteTags("route_hiking_=yes route_bicycle_mtb=yes", relation("bicycle;hiking", "mtb"));
  }

  @Test
  public void listsWithNetworkNotInLookups() throws Exception {
    // foot + iwn and mtb + icn are not in the lookups
    assertRouteTags("route_hiking_iwn=yes", relation("hiking", "iwn"), relation("foot", "iwn"));
    assertRouteTags("route_hiking_iwn=yes", relation("hiking;foot", "iwn"));
    assertRouteTags("route_bicycle_icn=yes", relation("bicycle;mtb;foot", "icn;iwn"));

    assertRouteTags("", relation("foot", "unknown"));
    assertRouteTags("", relation("bicycle;foot", "unknown"));
    assertRouteTags("route_hiking_lwn=yes", relation("hiking", "lwn"), relation("mtb", "unknown"));
    assertRouteTags("route_hiking_lwn=yes", relation("hiking;mtb", "lwn;unknown"));
    assertRouteTags("", relation("foot;running", "lcn"));
  }

  @Test
  public void listsWithStateAndCycleHighway() throws Exception {
    // hiking routes have no lookup value for proposed
    String expected = "route_bicycle_rcn=proposed route_hiking_rwn=yes";
    assertRouteTags(expected, relation("bicycle", "rcn", "proposed", ""), relation("hiking", "rwn", "proposed", ""));
    assertRouteTags(expected, relation("bicycle;hiking", "rcn;rwn", "proposed", ""));

    assertRouteTags("route_bicycle_rcn=yes route_foot_rwn=yes cycle_highway=yes",
      relation("bicycle;foot", "rcn;rwn", "", "cycle_highway=yes"));
  }

  private static String[] relation(String route, String network) {
    return relation(route, network, "", "");
  }

  private static String[] relation(String route, String network, String state, String cycleHighway) {
    return new String[]{route, network, state, cycleHighway};
  }

  /**
   * check the tags that a way gets as a member of the given relations
   */
  private void assertRouteTags(String expected, String[]... relations) throws Exception {
    File relFile = temporaryFolder.newFile();
    try (DataOutputStream dos = new DataOutputStream(new FileOutputStream(relFile))) {
      for (String[] relation : relations) {
        MapCreatorBase.writeId(dos, 1);
        for (String value : relation) {
          dos.writeUTF(value);
        }
        MapCreatorBase.writeId(dos, WAY_ID);
        MapCreatorBase.writeId(dos, -1);
      }
    }

    RelationMerger merger = new RelationMerger();
    merger.init(relFile, new File(profileDir, "lookups.dat"), new File(profileDir, "trekking.brf"), new File(profileDir, "softaccess.brf"));

    int[] lookupData = expctxWay.createNewLookupData();
    expctxWay.addLookupValue("highway", "path", lookupData);
    WayData way = new WayData(WAY_ID);
    way.description = expctxWay.encode(lookupData);
    merger.nextWay(way);

    Assert.assertEquals(("highway=path " + expected).trim(), expctxWay.getKeyValueDescription(false, way.description));
  }
}
