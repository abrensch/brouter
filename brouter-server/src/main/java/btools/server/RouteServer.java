package btools.server;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.zip.GZIPOutputStream;

import btools.mapaccess.GraphNodeNamed;
import btools.router.OsmTrack;
import btools.router.ProfileCache;
import btools.router.RoutingContext;
import btools.router.RoutingEngine;
import btools.router.RoutingMonitor;
import btools.router.RoutingParamCollector;
import btools.server.request.RequestHandler;
import btools.server.request.ServerHandler;

public class RouteServer extends Thread implements Comparable<RouteServer>, RoutingMonitor {
  static final String HTTP_STATUS_OK = "200 OK";
  static final String HTTP_STATUS_BAD_REQUEST = "400 Bad Request";
  static final String HTTP_STATUS_FORBIDDEN = "403 Forbidden";
  static final String HTTP_STATUS_NOT_FOUND = "404 Not Found";
  static final String HTTP_STATUS_INTERNAL_SERVER_ERROR = "500 Internal Server Error";

  public ServiceContext serviceContext;

  private Socket clientSocket = null;
  private volatile boolean terminated;
  private volatile boolean stopRequested;
  private long starttime;

  private static Object threadPoolSync = new Object();

  public void stopRouter() {
    stopRequested = true;
  }

  @Override
  public boolean isTerminated() {
    return stopRequested;
  }

  @Override
  public void logError(String message, Throwable cause) {
    System.out.println("RouteServer: " + message + ": " + cause);
    cause.printStackTrace();
  }

  private static DateFormat tsFormat = new SimpleDateFormat("dd.MM.yy HH:mm", new Locale("en", "US"));

  private static String formattedTimeStamp(long t) {
    synchronized (tsFormat) {
      return tsFormat.format(new Date(System.currentTimeMillis()));
    }
  }

  public void run() {
    BufferedReader br = null;
    BufferedWriter bw = null;

    // first line
    String getline = null;
    String sIp = null;

    try {
      br = new BufferedReader(new InputStreamReader(clientSocket.getInputStream(), "UTF-8"));
      bw = new BufferedWriter(new OutputStreamWriter(clientSocket.getOutputStream(), "UTF-8"));

      String encodings = null;
      String xff = null; // X-Forwarded-For

      // more headers until first empty line
      for (; ; ) {
        // headers
        String line = br.readLine();
        if (line == null) {
          writeHttpHeader(bw, HTTP_STATUS_BAD_REQUEST);
          bw.flush();
          return;
        }
        if (line.length() == 0) {
          break;
        }
        if (getline == null) {
          getline = line;
        }
        line = line.toLowerCase();
        if (line.startsWith("accept-encoding: ")) {
          encodings = line.substring("accept-encoding: ".length());
        }
        if (line.startsWith("x-forwarded-for: ")) {
          xff = line.substring("x-forwarded-for: ".length());
        }
      }

      InetAddress ip = clientSocket.getInetAddress();
      sIp = xff == null ? (ip == null ? "null" : ip.toString()) : xff;

      String url = getline.split(" ")[1];

      RoutingParamCollector routingParamCollector = new RoutingParamCollector();
      Map<String, String> params = routingParamCollector.getUrlParams(url);

      long maxRunningTime = getMaxRunningTime();

      RequestHandler handler;
      if (params.containsKey("lonlats") && params.containsKey("profile")) {
        handler = new ServerHandler(serviceContext, params);
      } else {
        writeHttpHeader(bw, HTTP_STATUS_NOT_FOUND);
        bw.flush();
        return;
      }
      RoutingContext rc = new RoutingContext();
      List<GraphNodeNamed> wplist = routingParamCollector.getWayPointList(params.get("lonlats"));

      routingParamCollector.setParams(rc, wplist, params);
      rc.monitor = this;

      OsmTrack track;
      try {
        track = new RoutingEngine().doRun(serviceContext.segmentDir, new File(serviceContext.profileDir), wplist, rc, maxRunningTime);
      } catch (RuntimeException e) {
        writeHttpHeader(bw, HTTP_STATUS_BAD_REQUEST);
        bw.write(e.getMessage());
        bw.write("\n");
        bw.flush();
        return;
      }

      String headers = encodings == null || encodings.indexOf("gzip") < 0 ? null : "Content-Encoding: gzip\n";
      writeHttpHeader(bw, handler.getMimeType(), handler.getFileName(), headers, HTTP_STATUS_OK);
      if (headers != null) { // compressed
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Writer w = new OutputStreamWriter(new GZIPOutputStream(baos), "UTF-8");
        w.write(handler.formatTrack(track));
        w.close();
        bw.flush();
        clientSocket.getOutputStream().write(baos.toByteArray());
      } else {
        bw.write(handler.formatTrack(track));
      }
      bw.flush();
    } catch (Throwable e) {
      try {
        writeHttpHeader(bw, HTTP_STATUS_INTERNAL_SERVER_ERROR);
        bw.flush();
      } catch (IOException _ignore) {
      }
      System.out.println("RouteServer got exception (will continue): " + e);
      e.printStackTrace();
    } finally {
      if (br != null)
        try {
          br.close();
        } catch (Exception e) {
        }
      if (bw != null)
        try {
          bw.close();
        } catch (Exception e) {
        }
      if (clientSocket != null)
        try {
          clientSocket.close();
        } catch (Exception e) {
        }
      terminated = true;
      synchronized (threadPoolSync) {
        threadPoolSync.notifyAll();
      }
      long t = System.currentTimeMillis();
      long ms = t - starttime;
      System.out.println(formattedTimeStamp(t) + " ip=" + sIp + " ms=" + ms + " -> " + getline);
    }
  }


  public static void main(String[] args) throws Exception {
    System.out.println("BRouter " + OsmTrack.version + " / " + OsmTrack.versionDate);
    if (args.length != 4 && args.length != 5) {
      System.out.println("serve BRouter protocol");
      System.out.println("usage: java RouteServer <segmentdir> <profiledir> <port> <maxthreads> [bindaddress]");
      return;
    }

    ServiceContext serviceContext = new ServiceContext();
    serviceContext.segmentDir = new File(args[0]);
    serviceContext.profileDir = args[1];

    int maxthreads = Integer.parseInt(args[3]);

    ProfileCache.setSize(2 * maxthreads);

    PriorityQueue<RouteServer> threadQueue = new PriorityQueue<>();

    ServerSocket serverSocket = args.length > 4 ? new ServerSocket(Integer.parseInt(args[2]), 100, InetAddress.getByName(args[4])) : new ServerSocket(Integer.parseInt(args[2]));

    for (; ; ) {
      Socket clientSocket = serverSocket.accept();
      RouteServer server = new RouteServer();
      server.serviceContext = serviceContext;
      server.clientSocket = clientSocket;
      server.starttime = System.currentTimeMillis();

      // kill an old thread if thread limit reached

      cleanupThreadQueue(threadQueue);

      if (threadQueue.size() >= maxthreads) {
        synchronized (threadPoolSync) {
          // wait up to 2000ms (maybe notified earlier)
          // to prevent killing short-running threads
          long maxage = server.starttime - threadQueue.peek().starttime;
          long maxWaitTime = 2000L - maxage;
          if (maxWaitTime > 0) {
            threadPoolSync.wait(maxWaitTime);
          }
          long t = System.currentTimeMillis();
          System.out.println(formattedTimeStamp(t) + " contention! ms waited " + (t - server.starttime));
        }
        cleanupThreadQueue(threadQueue);
        if (threadQueue.size() >= maxthreads) {
          // no way... stop the oldest thread
          RouteServer oldest = threadQueue.poll();
          oldest.stopRouter();
          long t = System.currentTimeMillis();
          System.out.println(formattedTimeStamp(t) + " contention! ms killed " + (t - oldest.starttime));
        }
      }

      threadQueue.add(server);

      server.start();
    }
  }

  private static long getMaxRunningTime() {
    long maxRunningTime = 60000;
    String sMaxRunningTime = System.getProperty("maxRunningTime");
    if (sMaxRunningTime != null) {
      maxRunningTime = Integer.parseInt(sMaxRunningTime) * 1000;
    }
    return maxRunningTime;
  }

  private static void writeHttpHeader(BufferedWriter bw, String status) throws IOException {
    writeHttpHeader(bw, "text/plain", status);
  }

  private static void writeHttpHeader(BufferedWriter bw, String mimeType, String status) throws IOException {
    writeHttpHeader(bw, mimeType, null, status);
  }

  private static void writeHttpHeader(BufferedWriter bw, String mimeType, String fileName, String status) throws IOException {
    writeHttpHeader(bw, mimeType, fileName, null, status);
  }

  private static void writeHttpHeader(BufferedWriter bw, String mimeType, String fileName, String headers, String status) throws IOException {
    // http-header
    bw.write(String.format("HTTP/1.1 %s\n", status));
    bw.write("Connection: close\n");
    bw.write("Content-Type: " + mimeType + "; charset=utf-8\n");
    if (fileName != null) {
      bw.write("Content-Disposition: attachment; filename=\"" + fileName + "\"\n");
    }
    bw.write("Access-Control-Allow-Origin: *\n");
    if (headers != null) {
      bw.write(headers);
    }
    bw.write("\n");
  }

  private static void cleanupThreadQueue(PriorityQueue<RouteServer> threadQueue) {
    for (; ; ) {
      boolean removedItem = false;
      for (RouteServer t : threadQueue) {
        if (t.terminated) {
          threadQueue.remove(t);
          removedItem = true;
          break;
        }
      }
      if (!removedItem) {
        break;
      }
    }
  }

  @Override
  public int compareTo(RouteServer t) {
    return starttime < t.starttime ? -1 : (starttime > t.starttime ? 1 : 0);
  }

}
