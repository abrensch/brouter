package btools.mapcreator;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.util.List;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import btools.expressions.BExpressionContextWay;
import btools.expressions.BExpressionMetaData;
import btools.util.CompactLongSet;
import btools.util.FrozenLongSet;

/**
 * RelationMerger does 1 step in map processing:
 * <p>
 * - enrich ways with relation information
 *
 * @author ab
 */
public class RelationMerger extends MapCreatorBase {
  private Map<String, CompactLongSet> routesets;
  private CompactLongSet routesetall;
  private BExpressionContextWay expctxReport;
  private BExpressionContextWay expctxCheck;
  // private BExpressionContext expctxStat;

  private String[][] extraRelationTags = {{"cycle_highway", "yes"}};
  private Map<String, CompactLongSet> routeTagSets;


  private DataOutputStream wayOutStream;

  public static void main(String[] args) throws Exception {
    System.out.println("*** RelationMerger: merge relations into ways");
    if (args.length != 6) {
      System.out.println("usage: java RelationMerger <way-file-in> <way-file-out> <relation-file> <lookup-file> <report-profile> <check-profile>");

      return;
    }
    new RelationMerger().process(new File(args[0]), new File(args[1]), new File(args[2]), new File(args[3]), new File(args[4]), new File(args[5]));
  }

  public void init(File relationFileIn, File lookupFile, File reportProfile, File checkProfile) throws Exception {
    // read lookup + profile for relation access-check
    BExpressionMetaData metaReport = new BExpressionMetaData();
    expctxReport = new BExpressionContextWay(metaReport);
    metaReport.readMetaData(lookupFile);

    BExpressionMetaData metaCheck = new BExpressionMetaData();
    expctxCheck = new BExpressionContextWay(metaCheck);
    metaCheck.readMetaData(lookupFile);

    expctxReport.parseFile(reportProfile, "global");
    expctxCheck.parseFile(checkProfile, "global");
    // expctxStat = new BExpressionContext("way");

    // *** read the relation file into sets for each processed tag
    routesets = new HashMap<>();
    routesetall = new CompactLongSet();

    DataInputStream dis = createInStream(relationFileIn);
    try {
      for (; ; ) {
        long rid = readId(dis);
        String route = dis.readUTF();
        String network = dis.readUTF();
        String state = dis.readUTF();
        String chw = dis.readUTF();

        int value = "proposed".equals(state) ? 3 : 2; // 2=yes, 3=proposed

        List<CompactLongSet> tmpRoutesets = new ArrayList<>();
        for (String tagname : getRouteTagnames(route, network)) {
          if (expctxCheck.getLookupNameIdx(tagname) >= 0) {
            String key = tagname + "_" + value;
            CompactLongSet routeset = routesets.get(key);
            if (routeset == null) {
              routeset = new CompactLongSet();
              routesets.put(key, routeset);
            }
            tmpRoutesets.add(routeset);
          }
        }

        List<String> tmpRouteTagList = null;
        for (String[] tag: extraRelationTags) {
          if (chw.startsWith(tag[0]) && chw.endsWith(tag[1])) {
            int nameIdx = expctxCheck.getLookupNameIdx(tag[0]);
            if (nameIdx >= 0 && value == 2) { // value for route is not proposed
              int valueIdx = expctxCheck.getLookupValueIdx(nameIdx, tag[1]);
              if (valueIdx > 1) {
                String newTag = tag[0] + "_" + valueIdx;
                if (routeTagSets == null) {
                  routeTagSets = new HashMap<>();
                  routeTagSets.put(newTag, new CompactLongSet());
                }
                if (tmpRouteTagList == null) tmpRouteTagList = new ArrayList<>();
                tmpRouteTagList.add(newTag);
              }
            }
          }
        }



        for (; ; ) {
          long wid = readId(dis);
          if (wid == -1) break;
          // expctxStat.addLookupValue( tagname, "yes", null );
          for (CompactLongSet routeset : tmpRoutesets) {
            if (!routeset.contains(wid)) {
              routeset.add(wid);
              routesetall.add(wid);
            }
          }
          if (tmpRouteTagList != null) {
            for (String newTag: tmpRouteTagList) {
              CompactLongSet tmpRouteTags = routeTagSets.get(newTag);
              if (tmpRouteTags != null) tmpRouteTags.add(wid);
            }
          }
        }
      }
    } catch (EOFException eof) {
      dis.close();
    }
    for (String key : routesets.keySet()) {
      CompactLongSet routeset = new FrozenLongSet(routesets.get(key));
      routesets.put(key, routeset);
      System.out.println("marked " + routeset.size() + " routes for key: " + key);
    }
    if (routeTagSets != null) {
      for (String key : routeTagSets.keySet()) {
        CompactLongSet routeset = new FrozenLongSet(routeTagSets.get(key));
        routeTagSets.put(key, routeset);
        System.out.println("extra key " + routeset.size() + " routes for key: " + key);
      }
    }
  }

  /**
   * Get the lookup names for the route and network tags of a relation.
   * If one of them is a semicolon list (e.g. bicycle;foot + rcn;rwn), the result
   * is the same as for separate relations (bicycle + rcn and foot + rwn).
   */
  private static Collection<String> getRouteTagnames(String route, String network) {
    if (route.indexOf(';') < 0 && network.indexOf(';') < 0) {
      return Collections.singletonList("route_" + route + "_" + network);
    }

    Set<String> tagnames = new HashSet<>();
    Set<String> routes = splitList(route);
    for (String r : routes) {
      Set<String> networks = splitList(network);
      // leave out the networks that belong to other routes in the list
      for (String other : routes) {
        if (!getNetworkPattern(other).equals(getNetworkPattern(r))) {
          networks.removeIf(n -> n.matches(getNetworkPattern(other)));
        }
      }
      if (networks.isEmpty()) {
        networks.add("");
      }
      for (String n : networks) {
        tagnames.add("route_" + r + "_" + n);
      }
    }
    return tagnames;
  }

  /**
   * Get the pattern of the networks that belong to a route, e.g. lcn for bicycle
   */
  private static String getNetworkPattern(String route) {
    switch (route) {
      case "bicycle":
      case "mtb":
        return "[inrl]cn|mtb|radweit";
      case "foot":
      case "hiking":
      case "walking":
      case "running":
      case "nordic_walking":
        return "[inrl]wn";
      case "horse":
        return "[inrl]hn";
      case "canoe":
        return "[inrl]pn";
      default:
        return "";
    }
  }

  private static Set<String> splitList(String list) {
    Set<String> values = new HashSet<>();
    for (String value : list.split(";")) {
      values.add(value.trim());
    }
    values.remove("");
    return values;
  }

  public void process(File wayFileIn, File wayFileOut, File relationFileIn, File lookupFile, File reportProfile, File checkProfile) throws Exception {
    init(relationFileIn, lookupFile, reportProfile, checkProfile);

    // *** finally process the way-file
    wayOutStream = createOutStream(wayFileOut);
    new WayIterator(this, true).processFile(wayFileIn);
    wayOutStream.close();

//    System.out.println( "-------- route-statistics -------- " );
//    expctxStat.dumpStatistics();
  }

  @Override
  public void nextWay(WayData data) throws Exception {
    // propagate the route-bits
    if (routesetall.contains(data.wid)) {
      boolean ok = true;
      // check access and log a warning for conflicts
      expctxReport.evaluate(false, data.description);
      boolean warn = expctxReport.getCostfactor() >= 10000.;
      if (warn) {
        expctxCheck.evaluate(false, data.description);
        ok = expctxCheck.getCostfactor() < 10000.;

        System.out.println("** relation access conflict for wid = " + data.wid + " tags:" + expctxReport.getKeyValueDescription(false, data.description) + " (ok=" + ok + ")");
      }

      if (ok) {
        expctxReport.decode(data.description);
        for (String key : routesets.keySet()) {
          CompactLongSet routeset = routesets.get(key);
          if (routeset.contains(data.wid)) {
            int sepIdx = key.lastIndexOf('_');
            String tagname = key.substring(0, sepIdx);
            int val = Integer.parseInt(key.substring(sepIdx + 1));
            expctxReport.addSmallestLookupValue(tagname, val);
          }
        }
        if (routeTagSets != null) {
          for (String key: routeTagSets.keySet()) {
            CompactLongSet tmpRouteTags = routeTagSets.get(key);
            if (tmpRouteTags != null) {
              if (tmpRouteTags.contains(data.wid)) {
                int sepIdx = key.lastIndexOf('_');
                String tagname = key.substring(0, sepIdx);
                int val = Integer.parseInt(key.substring(sepIdx + 1));
                expctxReport.addLookupValue(tagname, val); // 2=yes
              }
            }
          }
        }
        data.description = expctxReport.encode();
      }
    }
    if (wayOutStream != null) {
      data.writeTo(wayOutStream);
    }
  }

}
