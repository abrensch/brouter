package btools.router;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

import btools.expressions.ProfileProvider;
import btools.mapaccess.PhysicalFile;
import btools.mapaccess.SegmentProvider;
import btools.util.RandomAccessInput;

/** Accesses data the way a SAF based client does: streams and FileChannel only */
public class ProviderRoutingTest {
  private static final File PROFILES = new File("../misc/profiles2");
  private static final File SEGMENTS = new File("../brouter-map-creator/build/resources/test/tmp/segments");

  private static final class ChannelInput implements RandomAccessInput {
    private final FileInputStream stream;
    private final FileChannel channel;

    ChannelInput(FileInputStream stream) {
      this.stream = stream;
      this.channel = stream.getChannel();
    }

    @Override
    public void readFully(long position, byte[] buffer, int offset, int length) throws IOException {
      ByteBuffer bb = ByteBuffer.wrap(buffer, offset, length);
      while (bb.hasRemaining()) {
        int n = channel.read(bb, position + length - bb.remaining());
        if (n < 0) throw new IOException("unexpected end of file");
      }
    }

    @Override
    public long length() throws IOException {
      return channel.size();
    }

    @Override
    public void close() throws IOException {
      stream.close();
    }
  }

  private final SegmentProvider segments = (name, secondary) -> {
    File f = new File(SEGMENTS, name);
    return f.exists() ? new ChannelInput(new FileInputStream(f)) : null;
  };

  private final ProfileProvider profiles = new ProfileProvider() {
    @Override
    public InputStream open(String name) throws IOException {
      File f = new File(PROFILES, name);
      return f.exists() ? new FileInputStream(f) : null;
    }

    @Override
    public long lastModified(String name) {
      return new File(PROFILES, name).lastModified();
    }
  };

  private static List<OsmNodeNamed> waypoints(double... lonLats) {
    double[] lons = new double[lonLats.length / 2];
    double[] lats = new double[lonLats.length / 2];
    for (int i = 0; i < lons.length; i++) {
      lons[i] = lonLats[2 * i];
      lats[i] = lonLats[2 * i + 1];
    }
    return new ArrayList<>(new RoutingParamCollector().readPositions(lons, lats));
  }

  private RoutingEngine run(boolean provider, String profile, int mode, double... lonLats) {
    RoutingContext rc = new RoutingContext();
    rc.turnInstructionMode = 2;
    RoutingEngine re;
    if (provider) {
      rc.localFunction = profile;
      rc.profileProvider = profiles;
      re = new RoutingEngine(null, null, segments, waypoints(lonLats), rc, mode);
    } else {
      rc.localFunction = new File(PROFILES, profile).getPath();
      re = new RoutingEngine(null, null, SEGMENTS, waypoints(lonLats), rc, mode);
    }
    re.quite = true;
    re.doRun(0);
    return re;
  }

  @Test
  public void sameRouteAsFileAccess() {
    for (String profile : new String[]{"trekking.brf", "shortest.brf", "car-vario.brf"}) {
      RoutingEngine a = run(false, profile, 0, 8.720897, 50.002515, 8.723658, 49.997510);
      RoutingEngine b = run(true, profile, 0, 8.720897, 50.002515, 8.723658, 49.997510);
      assertNull(a.getErrorMessage());
      assertNull(b.getErrorMessage());
      assertTrue(b.getFoundTrack().nodes.size() > 2);
      String gpxA = new FormatGpx(new RoutingContext()).format(a.getFoundTrack());
      assertEquals(gpxA, new FormatGpx(new RoutingContext()).format(b.getFoundTrack()));
    }
  }

  @Test
  public void sameElevationAsFileAccess() {
    String a = run(false, "dummy.brf", RoutingEngine.BROUTER_ENGINEMODE_GETELEV, 8.720897, 50.002515, 8.720897, 50.002515).getFoundInfo();
    String b = run(true, "dummy.brf", RoutingEngine.BROUTER_ENGINEMODE_GETELEV, 8.720897, 50.002515, 8.720897, 50.002515).getFoundInfo();
    assertNotNull(a);
    assertTrue(a, a.contains("<ele>"));
    assertEquals(a, b);
  }

  @Test
  public void missingSegmentMessage() {
    assertEquals("datafile E15_N45.rd5 not found", run(true, "trekking.brf", 0, 8.720897, 50.002515, 16.723658, 49.997510).getErrorMessage());
  }

  @Test
  public void integrityCheckWithChannel() throws IOException {
    for (File f : SEGMENTS.listFiles()) {
      assertNull(PhysicalFile.checkFileIntegrity(f.getName(), new ChannelInput(new FileInputStream(f))));
    }
  }

  @Test
  public void missingSegmentDirMessage() {
    RoutingContext rc = new RoutingContext();
    rc.localFunction = new File(PROFILES, "trekking.brf").getPath();
    File missing = new File(SEGMENTS, "does_not_exist");
    RoutingEngine re = new RoutingEngine(null, null, missing, waypoints(8.720897, 50.002515, 8.723658, 49.997510), rc, 0);
    re.quite = true;
    re.doRun(0);
    assertEquals("segment directory " + missing.getAbsolutePath() + " does not exist", re.getErrorMessage());
  }
}
