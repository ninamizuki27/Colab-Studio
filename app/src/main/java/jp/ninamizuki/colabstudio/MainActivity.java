package jp.ninamizuki.colabstudio;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.text.InputType;
import com.google.android.gms.auth.api.identity.*;
import com.google.android.gms.common.api.Scope;
import okhttp3.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final String API="https://colaboratory.googleapis.com";
    private static final String SCOPE="https://www.googleapis.com/auth/colaboratory";
    private static final MediaType JSON=MediaType.get("application/json");
    private final OkHttpClient http=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).readTimeout(60,TimeUnit.SECONDS).build();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService recovery=Executors.newSingleThreadScheduledExecutor();
    private final OkHttpClient wsHttp=http.newBuilder().readTimeout(0,TimeUnit.SECONDS).pingInterval(20,TimeUnit.SECONDS).build();
    private final ArrayList<JSONObject> specs=new ArrayList<>();
    private volatile String token="", runtime="", kernel="", kernelRuntime="";
    private volatile WebSocket socket;
    private volatile boolean executing=false, busy=false, uncertain=false;
    private boolean authPending=false;
    private EditText project, model, prompt, manual;
    private TextView status, log, output, phase;
    private ImageView image;
    private Spinner gpu;
    private Button create, release, test, text, picture, connect, refresh;
    private static final String DEFAULT_PROJECT="colab-studio-517512";
    private String quota=DEFAULT_PROJECT;
    private final String session=UUID.randomUUID().toString();
    private volatile long generation=0;

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(0xfff5f5f1); getWindow().setNavigationBarColor(0xfff5f5f1);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        scroll.setPadding(0, getResources().getIdentifier("status_bar_height","dimen","android")==0?24:getResources().getDimensionPixelSize(getResources().getIdentifier("status_bar_height","dimen","android")),0,80);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20),dp(12),dp(20),dp(24)); root.setBackgroundColor(0xfff5f5f1); root.setFocusableInTouchMode(true); scroll.addView(root); setContentView(scroll); root.requestFocus(); getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        label(root,"COLAB / STUDIO",26); label(root,"公式 API 接続テスト · 0.1.4",14);
        status=label(root,"未認証",17);
        runtime=getPreferences(0).getString("runtime","");
        if(!runtime.isEmpty()) status.setText("前回のランタイム: "+runtime);
        connect=button(root,"Googleでログイン",v->authorize());
        LinearLayout advanced=new LinearLayout(this); advanced.setOrientation(LinearLayout.VERTICAL); advanced.setVisibility(View.GONE);
        button(root,"接続の詳細設定・診断",v->advanced.setVisibility(advanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        root.addView(advanced);
        project=field(advanced,"Google Cloud プロジェクト ID",getPreferences(0).getString("project",DEFAULT_PROJECT));
        manual=field(advanced,"テスト用 OAuth アクセストークン（任意）","");
        manual.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(advanced,"一時トークンで認可をテスト",v->{if(busy||executing||authPending)return; token=manual.getText().toString().trim(); manual.setText(""); loadSpecs();});
        TextView cert=label(advanced,"パッケージ: "+getPackageName()+"\nSHA-1: "+certificateSha1(),12);cert.setTextIsSelectable(true);
        refresh=button(root,"GPU候補を更新",v->loadSpecs());
        gpu=new Spinner(this); root.addView(gpu,new LinearLayout.LayoutParams(-1,dp(52)));
        create=button(root,"ランタイムを起動",v->createRuntime());
        release=button(root,"ランタイムを解放",v->new AlertDialog.Builder(this).setMessage("このアプリで作成したランタイムを削除しますか？").setNegativeButton("取消",null).setPositiveButton("解放",(d,w)->releaseRuntime()).show());
        test=button(root,"GPU接続テスト",v->execute("import torch\nprint(torch.__version__)\nprint(torch.cuda.get_device_name(0) if torch.cuda.is_available() else 'CPU only')"));
        label(root,"GENERATION",20);
        model=field(root,"Hugging Face モデル ID","Qwen/Qwen2.5-0.5B-Instruct");
        button(root,"画像モデルの初期値に切替",v->model.setText("stabilityai/sd-turbo"));
        prompt=field(root,"プロンプト","日本語で短い物語を書いてください。"); prompt.setMinLines(3);
        text=button(root,"文章を生成",v->generate(false));
        picture=button(root,"画像を生成 (512px)",v->generate(true));
        phase=label(root,"",14); output=label(root,"",16); output.setTextIsSelectable(true);
        image=new ImageView(this); image.setAdjustViewBounds(true); root.addView(image,new LinearLayout.LayoutParams(-1,-2));
        label(root,"実行ログ",18); log=label(root,"",12); log.setTextIsSelectable(true);
        update();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout root,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(0xff242923);t.setPadding(0,dp(6),0,dp(6));root.addView(t);return t;}
    private EditText field(LinearLayout root,String hint,String value){EditText e=new EditText(this); e.setHint(hint); e.setText(value); e.setTextSize(15);root.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;}
    private Button button(LinearLayout root,String s,View.OnClickListener l){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(l);root.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private void ui(Runnable r){runOnUiThread(r);}
    private void note(String s){ui(()->{String next=log.getText()+"\n"+s;log.setText(next.length()>24000?next.substring(next.length()-24000):next);});}
    private void state(String s){ui(()->{status.setText(s);if(phase!=null)phase.setText(s);});}
    private void update(){ui(()->{boolean idle=!busy&&!executing&&!authPending;boolean auth=!token.isEmpty();connect.setEnabled(idle&&!authPending);refresh.setEnabled(idle&&auth);create.setEnabled(idle&&auth&&runtime.isEmpty()&&!specs.isEmpty());release.setEnabled(!busy&&auth&&!runtime.isEmpty());test.setEnabled(idle&&auth&&!runtime.isEmpty()&&!uncertain);text.setEnabled(test.isEnabled());picture.setEnabled(test.isEnabled());});}
    private String certificateSha1(){
        try{
            android.content.pm.Signature[] sig=getPackageManager().getPackageInfo(getPackageName(),android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            byte[] digest=java.security.MessageDigest.getInstance("SHA-1").digest(sig[0].toByteArray());
            StringBuilder s=new StringBuilder();
            for(byte n:digest){if(s.length()>0)s.append(":");s.append(String.format(java.util.Locale.US,"%02X",n&255));}
            return s.toString();
        }catch(Exception e){return "取得失敗";}
    }
    private void authError(String message){
        authPending=false;state("Google認可未完了");note(message);update();
        if(!isFinishing())new AlertDialog.Builder(this).setTitle("Google認可を完了できませんでした").setMessage(message+"\n\nエラー番号が10の場合はOAuthクライアント登録とAPK署名を確認してください。トークンやパスワードの共有は不要です。").setPositiveButton("閉じる",null).show();
    }
    private String authCode(Exception e){
        if(e instanceof com.google.android.gms.common.api.ApiException){
            int code=((com.google.android.gms.common.api.ApiException)e).getStatusCode();
            return "Google Play services: "+code+" ("+com.google.android.gms.common.api.CommonStatusCodes.getStatusCodeString(code)+")";
        }
        return e.getClass().getSimpleName();
    }
    private void authorize(){
        if(authPending||busy||executing)return;
        authPending=true;state("Google認可を開始…");update();
        try{
            AuthorizationRequest req=AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(SCOPE))).build();
            Identity.getAuthorizationClient(this).authorize(req).addOnSuccessListener(r->{
                if(r.hasResolution()){
                    state("Googleの認可画面でアカウントを選択してください");
                    try{startIntentSenderForResult(r.getPendingIntent().getIntentSender(),101,null,0,0,0);}catch(Exception e){authError("認可画面を開けません: "+authCode(e));}
                }else accept(r);
            }).addOnFailureListener(e->authError("認可開始失敗: "+authCode(e)));
        }catch(Exception e){authError("認可開始失敗: "+authCode(e));}
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req!=101)return;
        if(data==null){authError("Googleの認可画面から結果データが返りませんでした (resultCode="+res+")。キャンセル、またはOAuth設定の問題が考えられます。");return;}
        try{
            AuthorizationResult result=Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            if(res!=RESULT_OK){authError("認可画面が完了しませんでした (resultCode="+res+")");return;}
            accept(result);
        }catch(Exception e){authError("認可結果: "+authCode(e)+" / resultCode="+res);}
    }
    private void accept(AuthorizationResult r){
        authPending=false;
        token=r.getAccessToken()==null?"":r.getAccessToken();
        if(token.isEmpty()){authError("アクセストークンが返りませんでした");return;}
        state("Google認可成功 · Colab API接続中…");note("Google認可成功。Colab APIへ接続します。");update();loadSpecs();
    }
    private void saveProject(){quota=project.getText().toString().trim();if(quota.isEmpty())quota=DEFAULT_PROJECT;getPreferences(0).edit().putString("project",quota).apply();}
    private void remember(String r){runtime=r;getPreferences(0).edit().putString("runtime",r).commit();}
    private JSONObject obj(Object... kv)throws JSONException{JSONObject o=new JSONObject();for(int i=0;i<kv.length;i+=2)o.put((String)kv[i],kv[i+1]);return o;}
    private JSONObject request(Request.Builder b,String method,JSONObject body)throws Exception{
        RequestBody rb=body==null?null:RequestBody.create(body.toString(),JSON);
        if("POST".equals(method)&&rb==null)rb=RequestBody.create("{}",JSON);
        try(Response r=http.newCall(b.method(method,rb).build()).execute()){
            String raw=r.body()==null?"":r.body().string();
            if(!r.isSuccessful()){
                String msg="HTTP "+r.code();
                try{JSONObject error=new JSONObject(raw).optJSONObject("error");if(error!=null)msg+=" "+error.optString("status")+" "+error.optString("message");}catch(Exception ignored){}
                throw new IOException(msg);
            }
            return raw.isEmpty()?new JSONObject():new JSONObject(raw);
        }
    }
    private JSONObject api(String method,String path,JSONObject body)throws Exception{
        Request.Builder b=new Request.Builder().url(API+path).header("Authorization","Bearer "+token);
        if(!quota.isEmpty())b.header("X-Goog-User-Project",quota);
        return request(b,method,body);
    }
    private JSONObject waitOp(JSONObject op)throws Exception{
        for(int i=0;i<180;i++){
            if(op.optBoolean("done")){
                if(op.has("error"))throw new IOException(op.getJSONObject("error").optString("message","Operation failed"));
                return op.optJSONObject("response")==null?new JSONObject():op.getJSONObject("response");
            }
            String name=op.getString("name");if(!name.startsWith("operations/"))throw new IOException("Invalid operation name");
            Thread.sleep(2000);op=api("GET","/v1/"+name,null);
        }
        throw new IOException("操作確認がタイムアウト。ランタイム名を保持しました。再確認または解放してください。");
    }
    interface Job{void run()throws Exception;}
    private void job(Job j){if(busy)return;saveProject();busy=true;update();worker.execute(()->{try{j.run();}catch(Exception e){note(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());state("エラー · ログを確認");}finally{busy=false;update();}});}
    private void loadSpecs(){
        if(token.isEmpty()){note("先に認可してください");return;}
        job(()->{
            JSONObject sub=api("GET","/v1beta/subscription",null);note("Subscription: "+sub.optString("tier"));
            JSONArray arr=api("GET","/v1beta/runtimespecs",null).getJSONArray("runtimeSpecs");
            ArrayList<JSONObject> found=new ArrayList<>();ArrayList<String> names=new ArrayList<>();
            for(int i=0;i<arr.length();i++){JSONObject item=arr.getJSONObject(i), key=item.getJSONObject("key");if(item.optBoolean("eligible")&&"VARIANT_GPU".equals(key.optString("variant"))){found.add(key);names.add(key.optString("accelerator")+" / "+key.optString("shape"));}}
            ui(()->{specs.clear();specs.addAll(found);gpu.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,names));update();});
            state(found.isEmpty()?"利用可能なGPUなし":"認可成功 · "+found.size()+" GPU候補");
            if(!runtime.isEmpty()){try{api("GET","/v1beta/"+runtime,null);state("ランタイム接続済み: "+runtime);}catch(IOException e){note("前回のランタイム: "+e.getMessage());if(e.getMessage().startsWith("HTTP 404")){remember("");uncertain=false;kernel="";kernelRuntime="";}}}
        });
    }
    private void createRuntime(){
        int idx=gpu.getSelectedItemPosition();if(idx<0||idx>=specs.size()||!runtime.isEmpty())return;
        JSONObject spec=specs.get(idx);
        new AlertDialog.Builder(this).setMessage("GPUを確保するとCUを消費します。生成後に解放してください。").setNegativeButton("取消",null).setPositiveButton("起動",(d,w)->job(()->{
            String id="studio-"+UUID.randomUUID().toString().substring(0,12);remember("runtimes/"+id);
            state("GPU確保中…");try{
                JSONObject result=waitOp(api("POST","/v1beta/runtimes?runtimeId="+id+"&requestId="+UUID.randomUUID(),obj("runtimeSpec",spec)));
                if(result.has("name"))remember(result.getString("name"));state("GPU確保成功");note("Runtime: "+runtime);
            }catch(Exception e){note("起動未確認。解放ボタンから削除を確認できます。");throw e;}
        })).show();
    }
    private void releaseRuntime(){
        if(runtime.isEmpty())return;
        generation++;if(socket!=null){socket.cancel();socket=null;}executing=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        job(()->{String name=runtime;state("解放中…");try{JSONObject op=api("DELETE","/v1beta/"+name,null);if(op.has("name")||op.has("done"))waitOp(op);}catch(IOException e){if(!e.getMessage().startsWith("HTTP 404"))throw e;}remember("");kernel="";kernelRuntime="";uncertain=false;state("ランタイム解放済み");note("Released: "+name);});
    }
    private Request.Builder proxy(JSONObject c,String path)throws Exception{
        String base=c.getString("url");if(!base.startsWith("https://"))throw new IOException("Invalid runtime URL");
        return new Request.Builder().url(base.replaceAll("/+$","")+path).header("X-Colab-Runtime-Proxy-Token",c.getString("token"));
    }
    private void execute(String code){execute(code,false);}
    private boolean active(long gen){return gen==generation&&executing&&!isDestroyed();}
    private synchronized boolean finish(long gen,String s){
        if(!active(gen))return false;
        executing=false;
        ui(()->{if(gen!=generation)return;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);state(s);update();});
        return true;
    }
    private String persistedCode(String code,String file){
        return "import base64, json, os\n"
            +"studio_result=None\n"
            +"try:\n    exec(compile("+pythonText(code)+", '<colab-studio>', 'exec'), globals())\n"
            +"    if studio_result is None: raise RuntimeError('Generation result missing')\n"
            +"except BaseException as studio_error:\n"
            +"    studio_result={'kind':'error','text':type(studio_error).__name__+': '+str(studio_error)}\n"
            +"finally:\n"
            +"    with open('"+file+".tmp','w',encoding='utf-8') as studio_f: json.dump(studio_result,studio_f,ensure_ascii=False)\n"
            +"    os.replace('"+file+".tmp','"+file+"')\n"
            +"if studio_result['kind']=='error': raise RuntimeError(studio_result['text'])\n";
    }
    private void recoverResult(long gen,String target,String file,long start){
        if(!active(gen))return;
        if(SystemClock.elapsedRealtime()-start>TimeUnit.MINUTES.toMillis(15)){
            uncertain=true;
            note("15分以内に生成結果を確認できませんでした。処理が残っている可能性があるため、再試行前にランタイムを解放してください。");
            if(finish(gen,"結果未確認 · ランタイムを解放してください")){WebSocket ws=socket;if(ws!=null)ws.cancel();}
            return;
        }
        try{
            JSONObject conn=api("GET","/v1beta/"+target,null).getJSONObject("connectionInfo");
            JSONObject stored=request(proxy(conn,"/api/contents/"+file+"?type=file&format=text&content=1"),"GET",null);
            JSONObject result=new JSONObject(stored.getString("content"));
            String kind=result.optString("kind");
            if("text".equals(kind)){
                String value=result.getString("text");
                if(finish(gen,"実行完了 · GPU稼働中"))ui(()->{if(gen==generation)output.setText(value);});
            }else if("image".equals(kind)){
                byte[] bytes=android.util.Base64.decode(result.getString("png"),android.util.Base64.DEFAULT);
                Bitmap bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                if(bmp==null)throw new IOException("Invalid image data");
                if(finish(gen,"画像生成完了 · GPU稼働中"))ui(()->{if(gen==generation){output.setText("");image.setImageBitmap(bmp);}});
            }else if("error".equals(kind)){
                if(finish(gen,"実行失敗 · GPU稼働中"))note(result.optString("text"));
            }else throw new IOException("Unknown result format");
            if(gen==generation&&!executing){WebSocket ws=socket;if(ws!=null)ws.close(1000,"result received");}
            return;
        }catch(Exception ignored){
            // The result may not exist yet. Never resend a generation request.
        }
        if(active(gen)&&!recovery.isShutdown())recovery.schedule(()->recoverResult(gen,target,file,start),8,TimeUnit.SECONDS);
    }
    private void execute(String code,boolean persist){
        if(executing||busy||uncertain||runtime.isEmpty())return;
        executing=true;long gen=++generation;String target=runtime;output.setText("");image.setImageDrawable(null);state("実行準備中…");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);update();
        saveProject();worker.execute(()->{try{
            JSONObject c=api("GET","/v1beta/"+target,null).getJSONObject("connectionInfo");
            if(!active(gen))return;
            if(kernel.isEmpty()||!target.equals(kernelRuntime)){kernel=request(proxy(c,"/api/kernels"),"POST",obj("name","python3","path","")).getString("id");kernelRuntime=target;}
            String id=UUID.randomUUID().toString(), file="studio-result-"+id+".json";
            JSONObject msg=obj("header",obj("msg_id",id,"username","studio","session",session,"msg_type","execute_request","version","5.3"),"parent_header",obj(),"metadata",obj(),"content",obj("code",persist?persistedCode(code,file):code,"silent",false,"store_history",true,"user_expressions",obj(),"allow_stdin",false,"stop_on_error",true),"channel","shell","buffers",new JSONArray());
            if(!active(gen))return;
            socket=wsHttp.newWebSocket(proxy(c,"/api/kernels/"+kernel+"/channels?session_id="+session).build(),new WebSocketListener(){
                private boolean failed=false, resultSeen=false;
                private volatile boolean sent=false;
                @Override public void onOpen(WebSocket ws,Response res){
                    if(!active(gen)){ws.cancel();return;}
                    state("Python実行中…");
                    sent=ws.send(msg.toString());
                    if(!sent){finish(gen,"実行要求を送信できませんでした");ws.cancel();return;}
                    if(persist&&!recovery.isShutdown()){long start=SystemClock.elapsedRealtime();recovery.schedule(()->recoverResult(gen,target,file,start),8,TimeUnit.SECONDS);}
                }
                @Override public void onMessage(WebSocket ws,String raw){if(!active(gen))return;try{
                    JSONObject m=new JSONObject(raw);JSONObject parent=m.optJSONObject("parent_header");if(parent==null||!id.equals(parent.optString("msg_id")))return;
                    String type=m.optString("msg_type",m.optJSONObject("header")==null?"":m.getJSONObject("header").optString("msg_type"));JSONObject content=m.optJSONObject("content");if(content==null)return;
                    if("stream".equals(type)){
                        String t=content.optString("text");note(t);
                        for(String line:t.split("\n"))if(line.startsWith("STUDIO_STAGE:"))state(line.substring(13));
                        if(!persist&&!"stderr".equals(content.optString("name")))ui(()->{if(gen==generation)output.append(t);});
                    }
                    if("error".equals(type)){failed=true;note(content.optString("ename")+": "+content.optString("evalue"));}
                    if("display_data".equals(type)||"execute_result".equals(type)){
                        JSONObject data=content.optJSONObject("data");
                        if(data!=null){
                            if(data.has("image/png")){
                                byte[] bytes=android.util.Base64.decode(data.getString("image/png"),android.util.Base64.DEFAULT);
                                Bitmap bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                                if(bmp!=null){resultSeen=true;ui(()->{if(gen==generation){output.setText("");image.setImageBitmap(bmp);}});}
                            }else if(data.has("text/plain")){
                                String t=data.optString("text/plain");
                                if(t.startsWith("STUDIO_RESULT_TEXT:")){resultSeen=true;String value=t.substring(19);ui(()->{if(gen==generation)output.setText(value);});}
                                else if(!persist)ui(()->{if(gen==generation)output.append(t+"\n");});
                                else note(t);
                            }
                        }
                    }
                    if("execute_reply".equals(type)&&"error".equals(content.optString("status")))failed=true;
                    if("status".equals(type)&&"idle".equals(content.optString("execution_state"))){
                        if(failed||!persist||resultSeen){finish(gen,failed?"実行失敗 · GPU稼働中":"実行完了 · GPU稼働中");ws.close(1000,"done");}
                        else state("処理終了 · 保存された生成結果を取得中…");
                    }
                }catch(Exception e){note("出力解析エラー: "+e.getClass().getSimpleName());}}
                private void disconnected(String reason){
                    if(!active(gen))return;
                    note(reason);
                    if(persist&&sent){state("通信切断 · GPU上の生成結果を再取得中…");}
                    else{
                        if(sent)uncertain=true;
                        kernel="";finish(gen,sent?"接続エラー · ランタイムを解放してください":"接続エラー · 再試行可能");
                    }
                }
                @Override public void onFailure(WebSocket ws,Throwable e,Response r){disconnected("Jupyter接続切断: "+(r==null?e.getClass().getSimpleName():r.code()));}
                @Override public void onClosed(WebSocket ws,int code,String reason){disconnected("Jupyter接続終了: "+code);}
            });
        }catch(Exception e){if(active(gen)){note(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());kernel="";finish(gen,"実行準備エラー · GPUの解放を確認");}}});
    }
    // Encode data independently of Python source syntax (JSONObject.quote can escape /).
    private String pythonText(String value){
        String encoded=android.util.Base64.encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);
        return "base64.b64decode(\'"+encoded+"\').decode(\'utf-8\')";
    }
    private void generate(boolean pic){
        String m=model.getText().toString().trim(), p=prompt.getText().toString();
        if(!m.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")){note("モデルIDは owner/model 形式で入力");return;}
        String head="import torch, gc, base64\nfrom IPython.display import display\nassert torch.cuda.is_available(), 'GPU unavailable'\nmodel_id="+pythonText(m)+"\nprompt="+pythonText(p)+"\n";
        String cleanup="globals().pop('studio_model',None)\nglobals().pop('studio_pipe',None)\ngc.collect(); torch.cuda.empty_cache()\n";
        String code=pic?head+cleanup+"import io\nprint('STUDIO_STAGE:画像モデルを取得・読み込み中…',flush=True)\nfrom diffusers import AutoPipelineForText2Image\nstudio_pipe=AutoPipelineForText2Image.from_pretrained(model_id,torch_dtype=torch.float16,use_safetensors=True,token=False).to('cuda')\nprint('STUDIO_STAGE:GPUで画像を生成中…',flush=True)\nimg=studio_pipe(prompt,width=512,height=512,num_inference_steps=4,guidance_scale=0.0).images[0]\nbuf=io.BytesIO(); img.save(buf,format='PNG')\nstudio_result={'kind':'image','png':base64.b64encode(buf.getvalue()).decode('ascii')}\ndisplay(img)\n":head+cleanup+"print('STUDIO_STAGE:文章モデルを取得・読み込み中…',flush=True)\nfrom transformers import AutoTokenizer, AutoModelForCausalLM\ntok=AutoTokenizer.from_pretrained(model_id,trust_remote_code=False,token=False)\nstudio_model=AutoModelForCausalLM.from_pretrained(model_id,torch_dtype=torch.float16,use_safetensors=True,trust_remote_code=False,token=False).to('cuda')\ntry:\n    formatted=tok.apply_chat_template([{'role':'user','content':prompt}],tokenize=False,add_generation_prompt=True)\nexcept (ValueError, TypeError):\n    formatted=prompt\ninputs=tok(formatted,return_tensors='pt').to('cuda')\nprint('STUDIO_STAGE:GPUで文章を生成中…',flush=True)\nwith torch.inference_mode():\n    result=studio_model.generate(**inputs,max_new_tokens=256,do_sample=True,temperature=0.7)\ngenerated=tok.decode(result[0,inputs['input_ids'].shape[1]:],skip_special_tokens=True)\nstudio_result={'kind':'text','text':generated}\ndisplay({'text/plain':'STUDIO_RESULT_TEXT:'+generated},raw=True)\n";
        execute(code,true);
    }
    @Override protected void onDestroy(){generation++;executing=false;super.onDestroy();if(socket!=null)socket.cancel();recovery.shutdownNow();worker.shutdown();token="";}
}
