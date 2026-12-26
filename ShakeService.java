package app.dgvoice;
import android.app.*;
import android.content.*;
import android.hardware.*;
import android.os.*;

public class ShakeService extends Service implements SensorEventListener {
  static volatile boolean running, test, playing;
  private boolean sensing;
  static volatile String title = "";
  private android.media.session.MediaSession session;

  private void js(String code) {
    new Handler(Looper.getMainLooper()).post(() -> { if (MainActivity.web != null) MainActivity.web.evaluateJavascript(code, null); });
  }

  private Notification.Action button(int icon, String label, String action, int id) {
    PendingIntent p = PendingIntent.getService(this, id, new Intent(this, ShakeService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), label, p).build();
  }

  // Notification de lecture : précédent, lecture/pause, suivant
  private Notification media() {
    if (session == null) {
      session = new android.media.session.MediaSession(this, "DG VOICE");
      session.setCallback(new android.media.session.MediaSession.Callback() {
        @Override public void onPlay() { js("togglePlay()"); }
        @Override public void onPause() { js("togglePlay()"); }
        @Override public void onSkipToNext() { js("nextTrack()"); }
        @Override public void onSkipToPrevious() { js("previousTrack()"); }
      });
      session.setActive(true);
    }
    String name = title.isEmpty() ? "DG VOICE" : title;
    session.setMetadata(new android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE, name).build());
    session.setPlaybackState(new android.media.session.PlaybackState.Builder()
        .setActions(android.media.session.PlaybackState.ACTION_PLAY | android.media.session.PlaybackState.ACTION_PAUSE
            | android.media.session.PlaybackState.ACTION_PLAY_PAUSE | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
            | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS)
        .setState(playing ? android.media.session.PlaybackState.STATE_PLAYING : android.media.session.PlaybackState.STATE_PAUSED,
            android.media.session.PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
        .build());
    getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("media", "Lecture", NotificationManager.IMPORTANCE_LOW));
    return new Notification.Builder(this, "media").setSmallIcon(R.drawable.icon).setContentTitle(name)
        .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true)
        .addAction(button(android.R.drawable.ic_media_previous, "Précédent", "prev", 2))
        .addAction(button(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, "Lecture", "toggle", 3))
        .addAction(button(android.R.drawable.ic_media_next, "Suivant", "next", 4))
        .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
        .build();
  }
  private PowerManager.WakeLock lock;
  private int n;
  private boolean armed = true;
  private long last, block;

  private void refresh() {
    boolean on = getSharedPreferences("shake", MODE_PRIVATE).getBoolean("on", false);
    SensorManager sm = getSystemService(SensorManager.class);
    Sensor a = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    if (on && !sensing && a != null) sensing = sm.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
    if (!on && sensing) { sm.unregisterListener(this); sensing = false; }
    running = sensing;
    if (lock == null) lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dgvoice:shake");
    if ((sensing || playing) && !lock.isHeld()) lock.acquire();
    if (!sensing && !playing && lock.isHeld()) lock.release();
  }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && "quit".equals(i.getAction())) {
      if (MainActivity.current != null) MainActivity.current.finishAndRemoveTask();
      MainActivity.current = null;
      if (MainActivity.web != null) MainActivity.web.destroy();
      MainActivity.web = null;
      playing = false;
      stopSelf();
      return START_NOT_STICKY;
    }
    String action = i == null ? null : i.getAction();
    if ("prev".equals(action)) js("previousTrack()");
    if ("next".equals(action)) js("nextTrack()");
    if ("toggle".equals(action)) js("togglePlay()");
    startForeground(1, media());
    refresh();
    return START_NOT_STICKY;
  }

  @Override public void onSensorChanged(SensorEvent e) {
    SharedPreferences p = getSharedPreferences("shake", MODE_PRIVATE);
    float x = e.values[0], y = e.values[1], z = e.values[2];
    double f = Math.abs(Math.sqrt(x * x + y * y + z * z) - 9.81), thr = 22 - .16 * p.getInt("sens", 50);
    long t = SystemClock.elapsedRealtime();
    int need = p.getInt("count", 2);
    if (n > 0 && t - last > p.getInt("gap", 1200)) n = 0;
    if (f < thr / 2) armed = true;
    if (t < block || !armed || f < thr || (n > 0 && t - last < 200)) return;
    armed = false;
    last = t;
    n++;
    int count = n;
    boolean fired = n >= need;
    if (fired) { n = 0; block = t + 1000; }
    if (MainActivity.web == null) return;
    String js = test ? "window.dgMotion&&dgMotion(1," + count + "," + f + "," + fired + ")" : fired ? "nextTrack()" : null;
    if (js != null) new Handler(Looper.getMainLooper()).post(() -> { if (MainActivity.web != null) MainActivity.web.evaluateJavascript(js, null); });
  }

  @Override public void onAccuracyChanged(Sensor s, int a) {}
  @Override public IBinder onBind(Intent i) { return null; }

  @Override public void onDestroy() {
    getSystemService(SensorManager.class).unregisterListener(this);
    if (lock != null && lock.isHeld()) lock.release();
    running = false;
    if (session != null) session.release();
    super.onDestroy();
  }
}
