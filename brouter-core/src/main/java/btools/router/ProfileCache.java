/**
 * Container for routig configs
 *
 * @author ab
 */
package btools.router;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

import btools.expressions.BExpressionContextNode;
import btools.expressions.BExpressionContextWay;
import btools.expressions.BExpressionMetaData;
import btools.expressions.DirectoryProfileProvider;
import btools.expressions.ProfileProvider;

public final class ProfileCache {

  private static ProfileProvider lastLookupProvider;
  private static long lastLookupTimestamp;

  private BExpressionContextWay expctxWay;
  private BExpressionContextNode expctxNode;
  private ProfileProvider lastProfileProvider;
  private String lastProfileFile;
  private long lastProfileTimestamp;
  private boolean profilesBusy;
  private long lastUseTime;

  private static ProfileCache[] apc = new ProfileCache[1];
  private static boolean debug = Boolean.getBoolean("debugProfileCache");

  public static synchronized void setSize(int size) {
    apc = new ProfileCache[size];
  }

  public static synchronized boolean parseProfile(RoutingContext rc) {
    ProfileProvider provider = rc.profileProvider;
    String profileFile = rc.localFunction;
    if (provider == null) {
      String profileBaseDir = System.getProperty("profileBaseDir");
      if (profileBaseDir == null) {
        File f = new File(rc.localFunction);
        provider = new DirectoryProfileProvider(f.getParentFile());
        profileFile = f.getName();
      } else {
        // the profile may reside in a subfolder, the lookup table is always in the base folder
        provider = new DirectoryProfileProvider(new File(profileBaseDir));
        profileFile = rc.localFunction + ".brf";
      }
    }

    rc.profileTimestamp = provider.lastModified(profileFile) + rc.getKeyValueChecksum() << 24;
    long lookupTimestamp = provider.lastModified(ProfileProvider.LOOKUPS);

    // invalidate cache at lookup-table update
    if (!(provider.equals(lastLookupProvider) && lookupTimestamp == lastLookupTimestamp)) {
      if (lastLookupProvider != null) {
        System.out.println("******** invalidating profile-cache after lookup-file update ******** ");
      }
      apc = new ProfileCache[apc.length];
      lastLookupProvider = provider;
      lastLookupTimestamp = lookupTimestamp;
    }

    ProfileCache lru = null;
    int unusedSlot = -1;

    // check for re-use
    for (int i = 0; i < apc.length; i++) {
      ProfileCache pc = apc[i];

      if (pc != null) {
        if ((!pc.profilesBusy) && profileFile.equals(pc.lastProfileFile) && provider.equals(pc.lastProfileProvider)) {
          if (rc.profileTimestamp == pc.lastProfileTimestamp) {
            rc.expctxWay = pc.expctxWay;
            rc.expctxNode = pc.expctxNode;
            rc.readGlobalConfig();
            pc.profilesBusy = true;
            return true;
          }
          lru = pc; // name-match but timestamp-mismatch -> we overide this one
          unusedSlot = -1;
          break;
        }
        if (lru == null || lru.lastUseTime > pc.lastUseTime) {
          lru = pc;
        }
      } else if (unusedSlot < 0) {
        unusedSlot = i;
      }
    }

    BExpressionMetaData meta = new BExpressionMetaData();

    rc.expctxWay = new BExpressionContextWay(rc.memoryclass * 512, meta);
    rc.expctxNode = new BExpressionContextNode(0, meta);
    rc.expctxNode.setForeignContext(rc.expctxWay);

    try {
      InputStream lookups = provider.open(ProfileProvider.LOOKUPS);
      if (lookups == null) throw new IllegalArgumentException(ProfileProvider.LOOKUPS + " does not exist");
      meta.readMetaData(lookups);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }

    rc.expctxWay.parseFile(provider, profileFile, "global", rc.keyValues);
    rc.expctxNode.parseFile(provider, profileFile, "global", rc.keyValues);

    rc.readGlobalConfig();

    if (rc.processUnusedTags) {
      rc.expctxWay.setAllTagsUsed();
    }

    if (lru == null || unusedSlot >= 0) {
      lru = new ProfileCache();
      if (unusedSlot >= 0) {
        apc[unusedSlot] = lru;
        if (debug)
          System.out.println("******* adding new profile at idx=" + unusedSlot + " for " + profileFile);
      }
    }

    if (lru.lastProfileFile != null) {
      if (debug)
        System.out.println("******* replacing profile of age " + ((System.currentTimeMillis() - lru.lastUseTime) / 1000L) + " sec " + lru.lastProfileFile + "->" + profileFile);
    }

    lru.lastProfileTimestamp = rc.profileTimestamp;
    lru.lastProfileProvider = provider;
    lru.lastProfileFile = profileFile;
    lru.expctxWay = rc.expctxWay;
    lru.expctxNode = rc.expctxNode;
    lru.profilesBusy = true;
    lru.lastUseTime = System.currentTimeMillis();
    return false;
  }

  public static synchronized void releaseProfile(RoutingContext rc) {
    for (int i = 0; i < apc.length; i++) {
      ProfileCache pc = apc[i];

      if (pc != null) {
        // only the thread that holds the cached instance can release it
        if (rc.expctxWay == pc.expctxWay && rc.expctxNode == pc.expctxNode) {
          pc.profilesBusy = false;
          break;
        }
      }
    }
    rc.expctxWay = null;
    rc.expctxNode = null;
  }

}
