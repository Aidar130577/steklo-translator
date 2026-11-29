package kz.translator.probe;
import android.app.*;
import android.content.*;
import android.media.projection.*;
import android.os.*;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.translator.audio.PlaybackProbe;
public final class ProbeService extends Service {
 private final AtomicBoolean cancelled=new AtomicBoolean();
 private MediaProjection projection;
 private boolean running;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private NotificationManager nm;
 @Override public void onCreate(){super.onCreate();nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("probe","Проверка звука",NotificationManager.IMPORTANCE_DEFAULT));}
 private Notification note(String s){return new Notification.Builder(this,"probe").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Проверка звука").setContentText(s).setStyle(new Notification.BigTextStyle().bigText(s)).setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,ProbeActivity.class),PendingIntent.FLAG_IMMUTABLE)).addAction(new Notification.Action.Builder(null,"Стоп",PendingIntent.getService(this,1,new Intent(this,ProbeService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)).build()).build();}
 @Override public int onStartCommand(Intent i,int flags,int id){
 if(i!=null&&"stop".equals(i.getAction())){cancelled.set(true);stopSelf();return START_NOT_STICKY;}
 if(running)return START_NOT_STICKY;
 startForeground(1,note("Измерение разрешённого звука"));
 if(i==null){stopSelf();return START_NOT_STICKY;}
 Intent data=i.getParcelableExtra("consent");int uid=i.getIntExtra("uid",-1);
 if(data==null||uid<=0){stopSelf();return START_NOT_STICKY;}
 try{
 projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,data);
 if(projection==null)throw new IllegalStateException("No projection");
 projection.registerCallback(new MediaProjection.Callback(){@Override public void onStop(){cancelled.set(true);stopSelf();}},handler);
 running=true; MediaProjection p=projection;
 new Thread(()->{String result;try{var r=PlaybackProbe.run(p,uid,cancelled);result="Отсчёты: "+r.sampleCount()+", активные: "+r.activeSamples()+", пик: "+r.peak()+(r.cancelled()?" (отменено)":"");}catch(RuntimeException e){result="Ошибка захвата: "+e.getClass().getSimpleName();}String message=result;handler.post(()->{if(!cancelled.get()){nm.notify(2,note(message));stopSelf();}});},"audio-probe").start();
 }catch(RuntimeException e){nm.notify(2,note("Захват недоступен: "+e.getClass().getSimpleName()));stopSelf();}
 return START_NOT_STICKY;
 }
 @Override public void onDestroy(){cancelled.set(true);if(projection!=null){projection.stop();projection=null;}stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
