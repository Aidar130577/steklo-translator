package kz.translator.probe;
import android.app.*;
import android.content.*;
import android.media.projection.*;
import android.os.*;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.translator.audio.PlaybackProbe;
import kz.translator.audio.PlaybackStream;
public final class ProbeService extends Service {
 private final AtomicBoolean cancelled=new AtomicBoolean();
 private MediaProjection projection;
 private MediaProjection.Callback projectionCallback;
 private boolean running;
 private VideoDub dub;
 // Process-wide gate: a replacement Service must wait for AudioRecord cleanup.
 private static final AtomicBoolean workerActive=new AtomicBoolean();
 private final Handler handler=new Handler(Looper.getMainLooper());
 private NotificationManager nm;
 @Override public void onCreate(){super.onCreate();nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("probe","Проверка звука",NotificationManager.IMPORTANCE_DEFAULT));}
 private Notification note(String s){return new Notification.Builder(this,"probe").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Проверка звука").setContentText(s).setVisibility(Notification.VISIBILITY_PRIVATE).setStyle(new Notification.BigTextStyle().bigText(s)).setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,ProbeActivity.class),PendingIntent.FLAG_IMMUTABLE)).addAction(new Notification.Action.Builder(null,"Стоп",PendingIntent.getService(this,1,new Intent(this,ProbeService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)).build()).build();}
 @Override public int onStartCommand(Intent i,int flags,int id){
 if(i!=null&&"stop".equals(i.getAction())){cancelled.set(true);stopSelf();return START_NOT_STICKY;}
 if(running)return START_NOT_STICKY;
 startForeground(1,note("Измерение разрешённого звука"));
 if(workerActive.get()){nm.notify(2,note("Предыдущий захват ещё завершается. Повторите запуск."));stopSelf();return START_NOT_STICKY;}
 if(i==null){stopSelf();return START_NOT_STICKY;}
 Intent data=i.getParcelableExtra("consent");int uid=i.getIntExtra("uid",-1);
 if(data==null||uid<=0){stopSelf();return START_NOT_STICKY;}
 if(i.getBooleanExtra("dub",false)){
   dub=new VideoDub(this,i.getIntExtra("voice",0),text->nm.notify(1,note(text)));
   if(!dub.installed()){
     nm.notify(2,note("Скачайте модель в режиме голосового перевода."));
     stopSelf();
     return START_NOT_STICKY;
   }
   nm.notify(1,note("Слушаю разрешённый звук выбранного приложения"));
 }
 try{
 projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,data);
 if(projection==null)throw new IllegalStateException("No projection");
 projectionCallback=new MediaProjection.Callback(){@Override public void onStop(){cancelled.set(true);stopSelf();}};
 projection.registerCallback(projectionCallback,handler);
 running=true; MediaProjection p=projection;
 if(!workerActive.compareAndSet(false,true))throw new IllegalStateException("Previous capture active");
 try {
 VideoDub playback=dub;
 new Thread(()->{String result;try{
 if(playback!=null){
   PlaybackStream.run(this,p,uid,cancelled,playback::offer);
   result="Видеоперевод завершён";
 }else{
 var r=PlaybackProbe.run(this,p,uid,cancelled);result="Отсчёты: "+r.sampleCount()+", активные: "+r.activeSamples()+", пик: "+r.peak()+(r.cancelled()?" (отменено)":"");}}catch(SecurityException e){result="Нет разрешения на захват звука. Запустите проверку заново.";}catch(RuntimeException e){result="Ошибка захвата: "+e.getClass().getSimpleName();}finally{workerActive.set(false);}String message=result;handler.post(()->{if(!cancelled.get()){nm.notify(2,note(message));stopSelf();}});},"audio-probe").start();
 }catch(RuntimeException | Error e){workerActive.set(false);throw e;}
 }catch(RuntimeException e){nm.notify(2,note("Захват недоступен: "+e.getClass().getSimpleName()));stopSelf();}
 return START_NOT_STICKY;
 }
 @Override public void onDestroy(){cancelled.set(true);if(dub!=null)dub.close();MediaProjection p=projection; projection=null;
 MediaProjection.Callback cb=projectionCallback; projectionCallback=null;
 try {
 if(p!=null){
 if(cb!=null)try{p.unregisterCallback(cb);}catch(RuntimeException e){android.util.Log.w("ProbeService","Callback cleanup failed",e);}
 try{p.stop();}catch(RuntimeException e){android.util.Log.w("ProbeService","Projection cleanup failed",e);}
 }
 }finally{try{stopForeground(STOP_FOREGROUND_REMOVE);}finally{super.onDestroy();}}}
 @Override public IBinder onBind(Intent i){return null;}
}
