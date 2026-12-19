package com.revanced.patches.youtube.network.dpi;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;

public class ByeDpiNative {
    private static final String TAG = "ByeDpiNative";
    private static final String PREFS_NAME = "byedpi_youtube_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_ARGS = "args";

    /* Умный авто-каскад: ваша рабочая связка + автоматическое переключение на резервные стратегии при сбое */
    public static final String PRESET_AUTO_CASCADE =
            "-d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -r1+s -S -a1 " +
            "-As -d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -S -a1 " +
            "-At,r,s -s1+s -d1 -r1+s -S -a1 " +
            "-At,r,s -o1 -s2+s -r1+s -S -a1";

    public static final String PRESET_MOBILE_4G =
            "-d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -r1+s -S -a1 -As -d1 -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -S -a1";

    public static final String PRESET_AGGRESSIVE_SNI =
            "-s1+s -d1+s -r1+s -S -a1 -At,r,s -o1 -d2 -s3+s -r1+s -S -a1";

    private static final String KEY_VISIBLE = "visible_only";
    private static boolean desired;
    private static volatile String loadedArgs = "";
    private static boolean registered, attempted, hooked, visibleOnly, active;
    private static String status = "Ожидание открытия YouTube";
    private static WeakReference<Activity> currentActivity = new WeakReference<>(null);

    public static synchronized void start(Application app) {
        if (registered || app == null) return;
        if (android.os.Build.VERSION.SDK_INT >= 28 &&
                !app.getPackageName().equals(Application.getProcessName())) return;
        registerUiHook(app);
        registered = true;
        Log.i(TAG, "UI callbacks registered; engine deferred");
    }

    public static synchronized void start() {
        try {
            Class<?> cls = Class.forName("android.app.ActivityThread");
            Application app = (Application) cls.getMethod("currentApplication").invoke(null);
            if (app != null) start(app);
            else Log.w(TAG, "No application; engine not started");
        } catch (Throwable t) {
            Log.e(TAG, "Cannot register UI callbacks", t);
        }
    }

    private static void activate(boolean value) {
        value = value && desired;
        if (hooked && active != value) {
            setEnabled(value);
            active = value;
        }
    }

    private static String processAbi() {
        return android.os.Process.is64Bit() ? "arm64-v8a" : "armeabi-v7a";
    }

    // Use the signed APK's assets independently of native library splitting and ZIP alignment.
    private static void loadEngine(Context context) throws IOException {
        String abi = processAbi();
        if (!java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains(abi)) {
            throw new UnsatisfiedLinkError("Нужен ARM. Устройство " +
                    java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS));
        }
        String asset = "cxstx/byedpi/" + abi + "/libbyedpi_hook.so";
        File lib = File.createTempFile("byedpi-", ".so", context.getCodeCacheDir());
        try {
            try (InputStream input = context.getAssets().open(asset);
                 FileOutputStream output = new FileOutputStream(lib)) {
                if (!lib.setReadOnly()) throw new IOException("Не удалось защитить библиотеку");
                byte[] buffer = new byte[16384];
                int n;
                while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
            }
            System.load(lib.getAbsolutePath());
        } finally {
            // Mapped pages remain valid after unlink on Android.
            if (!lib.delete()) Log.w(TAG, "Cannot remove temporary engine file");
        }
    }

    // Activity callbacks run on the main thread. Never initialize from a background job.
    private static void ensureStarted(Activity a) {
        if (attempted) return;
        attempted = true;
        try {
            SharedPreferences prefs = a.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            visibleOnly = prefs.getBoolean(KEY_VISIBLE, false);
            desired = prefs.getBoolean(KEY_ENABLED, true);
            if (!desired) {
                status = "Выключено";
                return;
            }
            loadEngine(a);
            int res = initHooks();
            if (res != 0) {
                status = "Ошибка подключения: " + res;
                Log.e(TAG, status);
                return;
            }
            hooked = true;
            loadedArgs = prefs.getString(KEY_ARGS, PRESET_AUTO_CASCADE);
            initByeDPIWithArgs(loadedArgs);
            activate(true);
            status = "Прокси ещё не готов или остановлен";
        } catch (Throwable t) {
            hooked = false;
            status = "Ошибка запуска (" + processAbi() + ", Android " +
                    android.os.Build.VERSION.RELEASE + ")\n" + t;
            Log.e(TAG, status, t);
        }
    }

    private static native boolean proxyReady();

    private static void registerUiHook(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            private int started;
            @Override public void onActivityPreCreated(Activity a, Bundle b) { ensureStarted(a); }
            @Override public void onActivityCreated(Activity a, Bundle b) { ensureStarted(a); }
            @Override public void onActivityStarted(Activity a) {
                ensureStarted(a);
                started++;screens=started;
                activate(true);
            }
            @Override public void onActivityStopped(Activity a) {
                if (started > 0) started--;screens=started;
                if (started == 0 && visibleOnly) activate(false);
            }
            @Override
            public void onActivityResumed(Activity activity) {
                currentActivity = new WeakReference<>(activity);
            }

            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
    }

    private static final String CUSTOM = "custom_saved_v2";
    private static final String[] PROFILES = {
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -a1",
        "-d1 -s1+s -d1+s -s3+s -d6+s -s12+s -d14+s -s20+s -d24+s -s30+s -a1",
        "-d1 -s1+s -s3+s -s6+s -s9+s -s12+s -s15+s -s20+s -s30+s -a1",
        PRESET_AUTO_CASCADE, PRESET_MOBILE_4G, PRESET_AGGRESSIVE_SNI
    };
    private static final String[] TITLES = {"Профиль 11", "Профиль 12", "Профиль 14", "Авто-каскад", "4G+ · профиль 02", "SNI + OOB", "Своя стратегия"};
    private static final int CUSTOM_ID = PROFILES.length;
    private static int index(String value) {
        for (int i=0; i<PROFILES.length; ++i) if (PROFILES[i].equals(value)) return i;
        return CUSTOM_ID;
    }
    private static final int BG = 0xff141518, CARD = 0xff222429, WHITE = 0xfff5f6fa,
        SUB = 0xffb6bbc7, BLUE = 0xffa8cbff, INK = 0xff102b48, WARN = 0xffffcf88;
    private static int dp(Context c, int n) {
        return Math.round(c.getResources().getDisplayMetrics().density*n);
    }
    private static android.graphics.drawable.GradientDrawable shape(Context c, int color, int radius) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(c,radius)); return d;
    }
    private static void pad(View v, int x, int y) {
        int w=dp(v.getContext(),x), h=dp(v.getContext(),y); v.setPadding(w,h,w,h);
    }
    private static TextView text(Context c, String title, int size, int color, boolean bold) {
        TextView v=new TextView(c); v.setText(title); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        return v;
    }
    private static TextView action(Context c,String title,int bg,int fg) {
        TextView t=text(c,title,15,fg,true); t.setGravity(Gravity.CENTER); t.setMinHeight(dp(c,48));
        pad(t,14,10); t.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x339bc5ff),shape(c,bg,24),shape(c,WHITE,24)));
        t.setFocusable(true); return t;
    }
    static Activity resumedActivity(){ return currentActivity.get(); }
    public static void showSettingsDialog(Activity a) {
        if (a==null || a.isFinishing() || a.isDestroyed()) return;
        try { new Panel(a).show(); } catch (RuntimeException e) { Log.e(TAG,"Cannot open settings",e); }
    }

    private static native boolean stopEngine();
    private static final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile int screens;
    private static final String[] HOSTS={
        "rr1---sn-4axm-n8vs.googlevideo.com", "rr4---sn-jvhnu5g-c35d.googlevideo.com",
        "rr1---sn-ug5onuxaxjvh-n8v6.googlevideo.com", "rr1---sn-xguxaxjvh-gufl.googlevideo.com",
        "rr1---sn-8ph2xajvh-5xge.googlevideo.com", "rr1---sn-gvnuxaxjvh-o8ge.googlevideo.com",
        "youtubei.googleapis.com", "i.ytimg.com"
    };
    private static final int VIDEO=6;
    private static boolean switchTo(String args){
        if(!stopEngine())return false;
        initByeDPIWithArgs(args);
        long until=android.os.SystemClock.elapsedRealtime()+1100;
        while(!proxyReady() && android.os.SystemClock.elapsedRealtime()<until) android.os.SystemClock.sleep(15);
        return proxyReady();
    }
    // Fixed destinations only. Probe the HTTP response over verified TLS; no redirects, cookies or account data.
    private static final class Sample {
        int id,video,other;
        long millis;
        Sample(int profile){id=profile;}
        int count(){return video+other;}
        long mean(){return count()==0?Long.MAX_VALUE:millis/count();}
        boolean better(Sample s){
            if(video==0)return false;
            if(s==null || video!=s.video)return s==null || video>s.video;
            if(other!=s.other)return other>s.other;
            return mean()<s.mean();
        }
        String label(){return TITLES[id]+"  ·  видео "+video+"/"+VIDEO+"  ·  API/превью "+other+"/2"+(count()>0?"  ·  "+mean()+" мс":"");}
    }
    private static class Probe implements java.util.concurrent.Callable<Long> {
        final String host; final java.net.Socket plain=new java.net.Socket(java.net.Proxy.NO_PROXY);
        Probe(String h){host=h;}
        void close(){try{plain.close();}catch(Exception ignored){}}
        public Long call(){
            long begin=android.os.SystemClock.elapsedRealtime();
            try {
                plain.connect(new java.net.InetSocketAddress("127.0.0.1",18080),400);
                plain.setSoTimeout(1800);
                java.io.OutputStream out=plain.getOutputStream();java.io.DataInputStream in=new java.io.DataInputStream(plain.getInputStream());
                out.write(new byte[]{5,1,0});out.flush();if(in.readUnsignedShort()!=1280)return -1L;
                byte[] name=host.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                byte[] req=new byte[name.length+7]; req[0]=5;req[1]=1;req[3]=3;req[4]=(byte)name.length;
                System.arraycopy(name,0,req,5,name.length);req[req.length-2]=1;req[req.length-1]=(byte)187;out.write(req);out.flush();
                if(in.readUnsignedShort()!=1280 || in.read()!=0)return -1L;
                int type=in.read();int n=type==1?4:type==4?16:type==3?in.read():-1;if(n<1)return -1L;
                in.readFully(new byte[n+2]);
                javax.net.ssl.SSLSocketFactory f=(javax.net.ssl.SSLSocketFactory)javax.net.ssl.SSLSocketFactory.getDefault();
                try(javax.net.ssl.SSLSocket tls=(javax.net.ssl.SSLSocket)f.createSocket(plain,host,443,true)) {
                    javax.net.ssl.SSLParameters params=tls.getSSLParameters();
                    params.setEndpointIdentificationAlgorithm("HTTPS");tls.setSSLParameters(params);
                    tls.setSoTimeout(1800);tls.startHandshake();
                    if(!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(host,tls.getSession()))return -1L;
                    String head="HEAD / HTTP/1.1\r\nHost: "+host+"\r\nConnection: close\r\n\r\n";
                    tls.getOutputStream().write(head.getBytes(java.nio.charset.StandardCharsets.US_ASCII));tls.getOutputStream().flush();
                    byte[] line=new byte[12];new java.io.DataInputStream(tls.getInputStream()).readFully(line);
                    String http=new String(line,java.nio.charset.StandardCharsets.US_ASCII);
                    if(!http.matches("HTTP/1\\.[01] [234][0-9][0-9]"))return -1L;
                    return android.os.SystemClock.elapsedRealtime()-begin;
                }
            }catch(Exception ignored){return -1L;}finally{close();}
        }
    }

    private static class Panel implements android.text.TextWatcher {
        public void beforeTextChanged(CharSequence v,int start,int count,int after){}
        public void onTextChanged(CharSequence v,int start,int before,int count){}
        public void afterTextChanged(android.text.Editable e){render();}
        final Activity a;
        final android.app.Dialog dlg;
        final Context c;
        final SharedPreferences prefs;
        final LinearLayout root, body, options;
        final ScrollView scroll;
        final TextView selected, statusTitle, statusInfo, notice, save;
        final android.widget.Switch enable, foreground;
        final EditText custom;
        final android.widget.RadioGroup list;
        int choice;
        String saved;
        LinearLayout column(int bg,int px,int py) {
            LinearLayout v=new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL);
            v.setBackground(shape(c,bg,18)); pad(v,px,py);return v;
        }
        void add(LinearLayout parent,View child,int gap) {
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.topMargin=dp(c,gap);parent.addView(child,p);
        }
        android.widget.Switch toggle(String label,boolean on) {
            android.widget.Switch s=new android.widget.Switch(c); s.setText(label);s.setTextSize(16);s.setTextColor(WHITE);
            s.setChecked(on);s.setMinHeight(dp(c,48));s.setSwitchPadding(dp(c,12));
            int[][] states={{android.R.attr.state_checked},{}};
            s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{BLUE,0xffc7cad1}));
            s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xff3c618e,0xff53565e}));
            return s;
        }
        Panel(Activity act) {
            a=act;dlg=new android.app.Dialog(a,android.R.style.Theme_Material_Dialog_NoActionBar);
            c=dlg.getContext();prefs=a.getSharedPreferences(PREFS_NAME,Context.MODE_PRIVATE);
            saved=prefs.getString(KEY_ARGS,PRESET_AUTO_CASCADE);choice=index(saved);
            root=column(BG,16,12);root.setBackground(shape(c,BG,26));
            LinearLayout header=new LinearLayout(c);header.setGravity(Gravity.CENTER_VERTICAL);pad(header,4,4);
            header.addView(text(c,"ByeDPI",25,WHITE,true),new LinearLayout.LayoutParams(0,-2,1));
            TextView badge=text(c,"1.0.0",11,BLUE,true);badge.setBackground(shape(c,0xff24364f,14));pad(badge,11,5);header.addView(badge);
            add(root,header,0);
            scroll=new ScrollView(c);scroll.setVerticalScrollBarEnabled(false);
            body=column(BG,0,0);body.setFocusableInTouchMode(true);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
            root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout diag=column(0xff1c2935,15,12);
            statusTitle=text(c,"",15,BLUE,true);statusInfo=text(c,"",13,SUB,false);
            add(diag,statusTitle,0);add(diag,statusInfo,4);add(body,diag,10);
            diag.setOnClickListener(v -> refresh());
            LinearLayout settings=column(CARD,15,8);
            enable=toggle("Включить ByeDPI",prefs.getBoolean(KEY_ENABLED,true));
            foreground=toggle("Только на экране",prefs.getBoolean(KEY_VISIBLE,false));
            add(settings,enable,0);View line=new View(c);line.setBackgroundColor(0xff373940);settings.addView(line,new LinearLayout.LayoutParams(-1,dp(c,1)));
            add(settings,foreground,0);
            TextView hint=text(c,"В фоне новые соединения пойдут напрямую. Музыка может прерваться.",13,SUB,false);
            hint.setPadding(0,0,0,dp(c,6));add(settings,hint,0);add(body,settings,12);
            setupPicker();
            add(body,text(c,"Стратегия",18,WHITE,true),18);
            selected=action(c,"",CARD,BLUE);selected.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);add(body,selected,8);
            options=column(CARD,12,10);add(body,options,6);
            add(options,text(c,"Результаты из твоего теста, не текущая скорость",13,SUB,false),0);
            list=new android.widget.RadioGroup(c);list.setOrientation(LinearLayout.VERTICAL);
            for (int i=0;i<TITLES.length;i++) {
                android.widget.RadioButton r=new android.widget.RadioButton(c);r.setId(View.generateViewId());
                r.setText(TITLES[i]+(i<3?"   ·   24/32":i==4?"   ·   22/32":""));
                r.setTextSize(15);r.setTextColor(WHITE);r.setMinHeight(dp(c,46));r.setButtonTintList(android.content.res.ColorStateList.valueOf(BLUE));
                list.addView(r,new android.widget.RadioGroup.LayoutParams(-1,-2));
            }
            add(options,list,4);list.check(list.getChildAt(choice).getId());options.setVisibility(View.GONE);
            selected.setOnClickListener(v->{ options.setVisibility(options.getVisibility()==View.GONE?View.VISIBLE:View.GONE); render();
                if(options.getVisibility()==View.VISIBLE) scroll.post(()->scroll.smoothScrollTo(0,selected.getTop())); });
            custom=new EditText(c);custom.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            custom.setTypeface(android.graphics.Typeface.MONOSPACE);custom.setTextSize(14);custom.setTextColor(WHITE);custom.setHintTextColor(SUB);
            custom.setMinLines(3);custom.setGravity(Gravity.TOP);custom.setHint("Вставь одну строку аргументов");custom.setBackground(shape(c,CARD,14));pad(custom,12,10);
            custom.setText(choice==CUSTOM_ID?saved:prefs.getString(CUSTOM,""));add(body,custom,8);
            list.setOnCheckedChangeListener((group,id)->{
                View r=group.findViewById(id);if(r==null)return;choice=group.indexOfChild(r);options.setVisibility(View.GONE);render();
                scroll.post(()->scroll.smoothScrollTo(0,selected.getTop()));
            });
            TextView copy=action(c,"Копировать аргументы",BG,BLUE);add(body,copy,2);
            copy.setOnClickListener(v->{
                if(value().isEmpty())return;
                android.content.ClipboardManager m=(android.content.ClipboardManager)c.getSystemService(Context.CLIPBOARD_SERVICE);
                if(m!=null){m.setPrimaryClip(android.content.ClipData.newPlainText("ByeDPI",value()));copy.setText("Скопировано");copy.postDelayed(()->copy.setText("Копировать аргументы"),1600);}
            });
            notice=text(c,"",13,WARN,false);notice.setPadding(0,0,0,dp(c,10));add(body,notice,2);
            LinearLayout footer=new LinearLayout(c);footer.setGravity(Gravity.CENTER_VERTICAL);
            TextView cancel=action(c,"Закрыть",BG,SUB);cancel.setOnClickListener(v->{if(saveEnabled())dlg.dismiss();});
            footer.addView(cancel,new LinearLayout.LayoutParams(0,-2,1));
            save=action(c,"Применить",BLUE,INK);footer.addView(save,new LinearLayout.LayoutParams(0,-2,1.35f));add(root,footer,8);
            save.setOnClickListener(v->persist());
            enable.setOnCheckedChangeListener((b,on)->render());
            custom.addTextChangedListener(this);
            render(); refresh();
        }
        String value(){return choice==CUSTOM_ID?custom.getText().toString().trim():PROFILES[choice];}
        boolean saveEnabled(){return scanning || save.isEnabled();}
        void refresh(){
            if(scanning)return;
            boolean ready=hooked && proxyReady();
            statusTitle.setText(!desired?"Выключено":!hooked && status.equals("Выключено")?"Ожидает перезапуска":ready && active?"●  Локальный прокси готов":status);
            statusInfo.setText((ready && active?"Сейчас: "+TITLES[index(loadedArgs)]+"  ·  ":"")+"Нажми, чтобы обновить статус");
        }
        boolean pending(){return enable.isChecked() && (!hooked || !value().equals(loadedArgs));}
        void render(){
            boolean on=enable.isChecked();foreground.setEnabled(on);foreground.setAlpha(on?1f:.5f);
            selected.setText((value().equals(saved)?"Сохранено: ":"Выбор: ")+TITLES[choice]+(options.getVisibility()==View.VISIBLE?"   ▴":"   ▾"));
            custom.setVisibility(choice==CUSTOM_ID?View.VISIBLE:View.GONE);
            notice.setText(pending()?"Нажми «Применить», затем открой ролик заново.":"Настройки применяются к новым соединениям.");
            notice.setTextColor(pending()?WARN:SUB);
        }
        final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
        TextView find,progress;
        LinearLayout results;
        volatile boolean cancelScan,scanning,closed;
        void post(Runnable r){main.post(()->{if(!closed && dlg.isShowing()) r.run();});}
        void lock(boolean lock){
            enable.setEnabled(!lock);foreground.setEnabled(!lock&&enable.isChecked());selected.setEnabled(!lock);
            custom.setEnabled(!lock);save.setEnabled(!lock);save.setAlpha(lock?.4f:1f);
            options.setVisibility(View.GONE);results.setEnabled(!lock);
            for(int i=0;i<results.getChildCount();i++)results.getChildAt(i).setEnabled(!lock);
        }
        boolean cancelled(){return cancelScan || closed || screens==0;}
        Sample measure(int id,java.util.concurrent.ExecutorService workers){
            Sample s=new Sample(id);
            java.util.ArrayList<Probe> tasks=new java.util.ArrayList<>();
            for(String h:HOSTS)tasks.add(new Probe(h));
            try {
                java.util.List<java.util.concurrent.Future<Long>> fs=workers.invokeAll(tasks,2600,java.util.concurrent.TimeUnit.MILLISECONDS);
                for(int k=0;k<fs.size();k++)try{
                    long ms=fs.get(k).get(); if(ms<0)continue;
                    if(k<VIDEO)s.video++;else s.other++;s.millis+=ms;
                }catch(Exception ignored){}
            }catch(InterruptedException ex){cancelScan=true;}
            finally{for(Probe p:tasks)p.close();}
            return s;
        }
        void setupPicker(){
            find=action(c,"Подобрать стратегию",BLUE,INK);add(body,find,12);
            progress=text(c,"4 профиля  ·  6 видеосерверов + 2 адреса интерфейса. Проверка прервёт текущие соединения. Видео не скачивается.",13,SUB,false);
            add(body,progress,8);results=column(BG,0,0);add(body,results,0);
            dlg.setOnDismissListener(d->{closed=true;cancelScan=true;});
            find.setOnClickListener(v->{
                if(scanning){cancelScan=true;find.setText("Останавливаю…");return;}
                if(!hooked||!desired||!enable.isChecked()){progress.setText("Сначала включи ByeDPI и примени настройку. Если движок ещё не запускался, открой приложение заново после остановки.");return;}
                if(!busy.compareAndSet(false,true)){progress.setText("Предыдущая операция ещё завершается.");return;}
                results.removeAllViews();lock(true);cancelScan=false;scanning=true;find.setText("Остановить подбор");
                statusTitle.setText("Идёт проверка");statusInfo.setText("Прежний профиль вернётся после замера");
                scroll.post(()->scroll.smoothScrollTo(0,find.getTop()));
                new Thread(this::scan,"ProfileCheck").start();
            });
        }
        void scan(){
            String previous=loadedArgs;
            java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(HOSTS.length);
            java.util.ArrayList<Sample> rows=new java.util.ArrayList<>();Sample best=null;
            try{
                int[] ids={0,1,2,4};
                for(int j=0;j<ids.length && !cancelled();j++){
                    final int id=ids[j],step=j+1;
                    post(()->progress.setText(step+" из 4   ·   "+TITLES[id]));
                    boolean ok=switchTo(PROFILES[id]);if(cancelled())break;
                    if(!ok){post(()->add(results,text(c,TITLES[id]+" · не запустился",13,WARN,false),6));continue;}
                    Sample row=measure(id,pool);if(cancelled())break;
                    rows.add(row);if(row.better(best))best=row;
                    post(()->add(results,text(c,row.label(),13,WHITE,false),8));
                }
            }catch(RuntimeException e){cancelScan=true;Log.w(TAG,"Profile check stopped",e);}
            finally{
                pool.shutdownNow();boolean restored=switchTo(previous);
                busy.set(false);Sample winner=best;
                post(()->{
                    scanning=false;lock(false);refresh();render();find.setText("Повторить подбор");
                    if(cancelScan||rows.isEmpty()||winner==null){
                        progress.setText(!restored?"Не удалось восстановить движок. Останови YouTube и открой снова.":cancelScan?"Подбор отменён. Возвращён прежний профиль.":"Видеоузлы не ответили. Стратегия не изменена.");return;
                    }
                    results.removeAllViews();
                    progress.setText((restored?"":"Не удалось вернуть старый профиль. ")+"Лучший в замере: "+TITLES[winner.id]+". Нажми на строку для выбора, затем «Применить». Ответ сервера не гарантирует воспроизведение.");
                    for(Sample x:rows){TextView item=action(c,x.label(),x==winner?0xff24364f:CARD,x==winner?BLUE:WHITE);
                        item.setTextSize(13);item.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);add(results,item,6);
                        item.setOnClickListener(v->{list.check(list.getChildAt(x.id).getId());render();});}
                    list.check(list.getChildAt(winner.id).getId());render();scroll.post(()->scroll.smoothScrollTo(0,find.getTop()));
                });
            }
        }
        void persist(){
            String args=value();
            if(args.isEmpty() || args.split("\\s+").length>121 || args.indexOf('\n')>=0 || args.indexOf('\r')>=0){
                custom.setError("Нужна одна стратегия, до 121 аргумента");custom.requestFocus();return;
            }
            if(!busy.compareAndSet(false,true)){notice.setText("Подожди завершения операции");return;}
            boolean on=enable.isChecked(),only=foreground.isChecked();
            SharedPreferences.Editor e=prefs.edit().putBoolean(KEY_ENABLED,on).putBoolean(KEY_VISIBLE,only).putString(KEY_ARGS,args);
            if(choice==CUSTOM_ID)e.putString(CUSTOM,args);else if(index(saved)==CUSTOM_ID)e.putString(CUSTOM,saved);
            lock(true);find.setEnabled(false);dlg.setCancelable(false);save.setText("Применяю…");
            String previous=loadedArgs;
            new Thread(()->{
                boolean change=on&&hooked&&(!args.equals(previous)||!proxyReady());
                boolean success=!change || switchTo(args);
                if(success)success=e.commit();
                boolean recovered=success||!change||switchTo(previous);
                final boolean ok=success;
                main.post(()->{
                    if(ok){
                        saved=args;visibleOnly=only;desired=on;
                        if(change) loadedArgs=args;
                        activate(on&&(!only||screens>0));
                    }
                    busy.set(false);
                    if(closed||!dlg.isShowing())return;
                    dlg.setCancelable(true);lock(false);find.setEnabled(true);save.setText("Применить");render();refresh();
                    if(!ok){progress.setText(recovered?"Не применилось. Возвращена прежняя стратегия.":"Ошибка запуска. Останови приложение и открой заново.");scroll.smoothScrollTo(0,find.getTop());return;}
                    if(on&&!hooked){
                        new android.app.AlertDialog.Builder(c).setTitle("Настройки сохранены").setMessage("При старте ByeDPI был выключен или не загрузился. Останови YouTube Morphe через Android и открой снова.").setNegativeButton("Позже",null).setPositiveButton("О приложении",(d,i)->{
                            try{a.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+a.getPackageName())));}catch(RuntimeException ignored){}
                        }).show();
                    }else{progress.setText(on?"Применено: "+TITLES[index(args)]+". Открой ролик заново.":"ByeDPI выключен для новых соединений."); scroll.smoothScrollTo(0,0);}
                });
            },"ProfileApply").start();
        }
        void show(){
            dlg.setContentView(root);android.view.Window w=dlg.getWindow();if(w==null)return;
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));w.setDimAmount(.62f);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            android.util.DisplayMetrics m=a.getResources().getDisplayMetrics();
            w.setLayout(Math.min(dp(c,480),m.widthPixels-dp(c,24)),Math.min(dp(c,640),(int)(m.heightPixels*.87f)));
            dlg.show();body.requestFocus();
        }
    }

    public static native void initByeDPI();
    public static native void initByeDPIWithArgs(String args);
    public static native void setEnabled(boolean enabled);
    public static native int initHooks();
}
