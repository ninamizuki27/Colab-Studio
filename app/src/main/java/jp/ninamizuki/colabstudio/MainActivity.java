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
    private static final String EMAIL_SCOPE="https://www.googleapis.com/auth/userinfo.email";
    private static final MediaType JSON=MediaType.get("application/json");
    private final OkHttpClient http=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).readTimeout(60,TimeUnit.SECONDS).build();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService recovery=Executors.newSingleThreadScheduledExecutor();
    private final OkHttpClient wsHttp=http.newBuilder().readTimeout(0,TimeUnit.SECONDS).pingInterval(20,TimeUnit.SECONDS).build();
    private final ArrayList<JSONObject> specs=new ArrayList<>();
    private volatile String token="", runtime="", kernel="", kernelRuntime="";
    private volatile String hfAccess="",hfUser="";
    private static final String HF_KEY_ALIAS="colabstudio.hf.aes.v1";
    private boolean hfRemembered=false;
    private Button hfAccountButton;
    private volatile WebSocket socket;
    private volatile boolean executing=false, busy=false, uncertain=false;
    private volatile boolean gpuRetryActive=false,gpuRetryCancelled=false;
    private volatile String gpuRetryTarget="";
    private Button gpuRetryStop,kernelResetButton;
    private static final String GPU_READY_CHANNEL="studio_gpu_ready_v1";
    private boolean authPending=false;
    private EditText project, model, prompt, manual;
    private LinearLayout extraPromptHost;
    private final ArrayList<PromptBlock> extraPromptBlocks=new ArrayList<>();
    private boolean restoringPromptBlocks=false;
    private TextView status, log, output, phase;
    private TextView dialogLog;
    private final StringBuilder logBuffer=new StringBuilder();
    private static final int LOG_LIMIT=100000;
    private final Runnable persistLog=()->saveLog();
    private ImageView image;
    private Spinner gpu;
    private Button create, release, test, text, picture, connect, refresh;
    private static final String DEFAULT_PROJECT="colab-studio-517512";
    private String quota=DEFAULT_PROJECT;
    private final String session=UUID.randomUUID().toString();
    private volatile long generation=0;

    private static final int BG=0xffffffff, INK=0xff171a22, MUTED=0xff626b79, GREEN=0xff255cf5, LINE=0xffe6e9f0, PURPLE=0xff8246f5;
    private final ExecutorService catalog=Executors.newSingleThreadExecutor();
    private final ExecutorService exportWorker=Executors.newSingleThreadExecutor();
    private final Map<String,View> pages=new LinkedHashMap<>();
    private final Map<String,Button> nav=new LinkedHashMap<>();
    private FrameLayout host;
    private LinearLayout shellRoot;
    private volatile boolean recoveryNotice=false;
    private volatile long recoveryIdleSince=0;
    private Button abandonRecoveryButton;
    private volatile boolean resultAuthNeeded=false;
    private volatile long lastResultAuthAttempt=0,lastResultErrorAt=0;
    private volatile String lastResultError="";
    private Button recoverButton;
    private boolean transferRequested=false;
    private static final String PENDING="pendingGeneration.v1";
    private double budgetEstimate=0,budgetSampleRate=0;
    private long budgetSampleAt=0;
    private boolean useSessionApi=false;
    private volatile String sessionGpu="",sessionShape="";
    private Button connectionMode,gpuPolicyButton,releasePolicyButton;
    private volatile boolean storageBusy=false;
    private volatile Call storageCall;
    private String pendingStorageId="",pendingStorageUrl="",pendingStorageName="";
    private TextView storageStatus;
    private Button driveConnect,storageFilter,storageCancel;
    private boolean libraryVideo=false,savedOnly=false;
    private volatile String driveReadyRuntime="",specialJob="";
    private static final String DRIVE_SCOPE="https://www.googleapis.com/auth/drive.file";
    private volatile String driveAccess="";private volatile long driveAccessAt=0;
    private Runnable driveAfterAuth;
    private boolean directDriveReady(){return !driveAccess.isEmpty()&&SystemClock.elapsedRealtime()-driveAccessAt<35*60000L;}
    private Button modelSourceButton,videoModelSourceButton;
    private volatile ScheduledFuture<?> resultPoll;
    private volatile JSONObject pollConnection;
    private volatile String pollTarget="";private volatile long pollConnectionAt=0;
    private volatile boolean fastResultSignal=false;
    private String modelSource(String id){String s=getPreferences(0).getString("modelSource.v2."+id,"web");return "drive".equals(s)&&driveSaved(id)?"drive":"local".equals(s)&&hasSavedCheckpoint(id)?"local":"web";}
    private String sourceLabel(String id){String s=modelSource(id);return "drive".equals(s)?"Drive（任意）":"local".equals(s)?"保存ファイル（任意）":"Hugging Face（推奨）";}
    private boolean apiDriveSaved(String id){return getPreferences(0).getBoolean("driveApi.v1."+id,false);}
    private String selectedGenerationModel(){return videoMode?videoModel:model.getText().toString().trim();}
    private volatile boolean driveAuthInProgress=false;
    private String uploadedRuntime="",uploadedKey="",uploadedPath="";
    private long uploadedSize=0;
    private static final int SAVE_CHECKPOINT=251,OPEN_CHECKPOINT=252;
    private final OkHttpClient downloadHttp=http.newBuilder().followRedirects(true).followSslRedirects(false).callTimeout(0,TimeUnit.SECONDS).build();
    private final OkHttpClient chunkHttp=http.newBuilder().retryOnConnectionFailure(false).writeTimeout(90,TimeUnit.SECONDS).build();
    private int gpuPolicy=1,releasePolicy=5;
    private long idleSince=0;
    private boolean autoReleaseBlocked=false;
    private final String[] gpuPolicyNames={"速度優先","バランス","消費CU優先"};
    private String[] gpuOrder(){if(videoMode&&WAN22.equals(videoModel))return gpuPolicy==2?new String[]{"L4","A100","G4"}:new String[]{"G4","A100","L4"};boolean flux=imageMode&&!videoMode&&model!=null&&model.getText().toString().toLowerCase(Locale.ROOT).contains("flux");return gpuPolicy==0?new String[]{"G4","A100","L4","T4"}:gpuPolicy==2?new String[]{"T4","L4","A100","G4"}:flux?new String[]{"L4","A100","G4","T4"}:new String[]{"L4","T4","A100","G4"};}
    private String releasePolicyName(){return releasePolicy<0?"手動で維持":releasePolicy==0?"生成後すぐ解放":releasePolicy+"分未使用で解放";}
    private LinearLayout bottomNav;
    private View bottomRule;
    private TextView balanceValue,balanceDetails,balanceUpdated,dailyValue,dailyDetail;
    private ProgressBar dailyBudgetBar;
    private TextView videoSizeSummary;
    private Button renewalButton;
    private int renewalDay=4;
    private String budgetAccount="",budgetDate="";
    private double budgetOpening=Double.NaN,budgetTarget=Double.NaN;
    private int budgetRenewalDay=0;
    private Button balanceRefresh,balanceWeb;
    private final ExecutorService balanceWorker=Executors.newSingleThreadExecutor();
    private final OkHttpClient balanceHttp=http.newBuilder().callTimeout(15,TimeUnit.SECONDS).build();
    private boolean balanceLoading=false,foreground=false;
    private double cuBalance=Double.NaN,cuRate=Double.NaN;
    private int sessionCount=-1;
    private long balanceAt=0,balanceAttempt=0;
    private String balanceError="";
    private TextView homePlan,homeGpu,runtimeInfo,genTitle,genHint,chatHistory,libraryHint;
    private LinearLayout imageOptions,textOptions,libraryRows;
    private EditText systemPrompt,temp,tokens,negative,width,height,steps,cfg,seed,search;
    private Button libraryType,saveImage,modelPicker,quickGpu,homeConnect,modeText,modeImage;
    private String queuedCode=null;
    private boolean gpuDialog=false;
    private boolean imageMode=false,libraryImages=false,hasImage=false,videoMode=false,videoFromImage=false;
    private static final int VIDEO_ORANGE=0xffec5b36,VIDEO_PICK=253;
    private static final String WAN="Wan-AI/Wan2.1-T2V-1.3B-Diffusers",LTX="Lightricks/LTX-Video",WAN22="Wan-AI/Wan2.2-TI2V-5B-Diffusers";
    private LinearLayout workBody,workModelCard,workPromptCard,workResultCard,videoSourceGroup;
    private LinearLayout imageTools,imageThumbs,tagSuggestions,worksRows;
    private LinearLayout imageFooter,imageAdvanced,imagePromptPanel,imageResultActions,imageEmpty,sourcePanel,tagChips;
    private LinearLayout imageWorkspace,compactActions,studioBody,studioPromptHost,studioStrengthArea,globalBar;
    private ScrollView studioScroll;
    private ViewGroup chatPromptParent;private int chatPromptIndex;private ViewGroup.LayoutParams chatPromptParams;
    private TextView studioSizeValue,studioSeedValue,studioReferenceValue,studioSourceValue,studioLoraValue;
    private ImageView studioSourceArt,studioRefArt;
    private StudioIconView studioSourceGlyph,studioRefGlyph;
    private Switch studioSeedSwitch,studioQualitySwitch,blindSwitch;
    private boolean blindMode=false,blindCanvas=false,blindZipBusy=false;
    private volatile String pendingBlindId="";
    private String blindCanvasBatch="";
    private TextView blindEmptyText;
    private View normalEmptyGlyph,blindEmptyGlyph;
    private LinearLayout blindActions;
    private Button blindShareButton,blindRevealButton,blindDeleteButton;
    private static final int WORK_HISTORY_LIMIT=1000,WORK_PAGE_SIZE=40;
    private final ArrayList<AspectTile> studioRatios=new ArrayList<>();
    private final ArrayList<Button> studioCounts=new ArrayList<>(),studioSamplers=new ArrayList<>();
    private final ArrayList<StudioSlider> studioSliders=new ArrayList<>();
    private final ArrayList<View> studioMutable=new ArrayList<>();
    private boolean syncingStudio=false;
    private StudioTags studioTags;
    private final ExecutorService tagWorker=Executors.newSingleThreadExecutor();
    private boolean tagLoading=false,tagAttempted=false;
    private String tagStatus="簡易辞書";private TextView studioDictionaryStatus;
    private Runnable tagRefresh,tagDebounce;
    private int tagSearchVersion=0,inlineTagVersion=0;
    private com.google.mlkit.nl.translate.Translator jaTranslator;
    private boolean translating=false;

    private String shownSourcePath="",shownReferencePath="";

    private ScrollView chatWorkspace;
    private FrameLayout imageCanvas;
    private HorizontalScrollView imageHistoryScroll,tagSuggestionScroll;
    private Button compactModel,compactGpu,compactPrompt,compactOptions,compactEdit;
    private TextView compactContext;
    private boolean promptEditorOpen=false;
    private String lastHistorySignature="";

    private Button imageRatioButton,imageConfigButton,imageFavorite,imageEditButton,imageMore,imagePromptToggle,tagModeButton,qualityButton,imageStop;
    private volatile boolean imageInterruptReady=false,imageInterruptRequested=false;
    private TextView imageSizeLabel,imagePromptSummary,imageTokenEstimate,imageFooterStatus,loadProgressDetail;
    private ProgressBar loadProgressBar;
    private long loadStageAt=0,loadSampleAt=0;
    private String loadStage="",loadDetail="";
    private int loadPercent=-1;
    private boolean tagMode=true,qualityTags=false,updatingSliders=false;
    private String imageMaskPath="",imageEditMode="normal",imageRefPath="",imageRefType="style",imageRegionPrompt="";
    private boolean regionUseBase=false,notificationGeneratePending=false,notificationGenerateImage=false;
    private TextView regionPromptLink;
    private final ArrayList<Button> studioResolutionTiles=new ArrayList<>();
    private static final int IMAGE_MAX_EDGE=3072;
    private static final int[] STUDIO_RESOLUTIONS={512,768,1024,1280,1536,2048,2560,3072};
    private int selectedResolutionPreset=0;private String selectedResolutionDimensions="";
    private long notificationUpdatedAt=0;
    private String notificationLastText="";
    private double imageRefScale=0.55;
    private JSONArray imageLoras=new JSONArray();
    private JSONObject imageComponents=new JSONObject();
    private TextView studioComponentSummary;
    private Button imageReferenceButton,imageLoraButton;
    private ImageView imageReferencePreview;
    private static final int REFERENCE_PICK=255;
    private final Map<String,String> tagDictionary=new LinkedHashMap<>();
    private final String[] tagGroups={"人物","髪・顔","表情","衣装","ポーズ","背景","光・画風","構図"};
    private final android.util.LruCache<String,Bitmap> thumbCache=new android.util.LruCache<>(32*1024*1024){@Override protected int sizeOf(String key,Bitmap value){return value.getByteCount();}};

    private Button imageSamplerButton,imageCountButton,imageSourceButton,worksFilterButton,worksFavoriteButton,variationButton,restoreImageButton,worksButton;
    private TextView imageSeedInfo;
    private EditText imageStrength,worksSearch;
    private ImageView imageSourcePreview;
    private String imageSampler="Default",imageSourcePath="",videoSourcePath="",parentWork="",selectedWork="";
    private int imageCount=1,worksFilter=0;
    private boolean worksFavorites=false,tagEditing=false;
    private volatile JSONObject draftWork=null,activeWork=null;
    private final ArrayList<JSONObject> imageBatch=new ArrayList<>();
    private static final int IMAGE_PICK=254;
    private static final String[] SAMPLERS={"Default","Euler","Euler a","DPM++ 2M Karras","DDIM"};
    private static final String[] TAGS={"masterpiece","best quality","high quality","highly detailed","1girl","1boy","solo","long hair","short hair","silver hair","black hair","blue eyes","green eyes","smile","looking at viewer","portrait","upper body","full body","close-up","from above","from below","dynamic pose","cinematic lighting","soft lighting","backlighting","rim lighting","depth of field","bokeh","night","sunset","rain","outdoors","indoors","cityscape","forest","flower","school uniform","dress","jacket","white background","simple background","anime style","watercolor","lineart","low quality","bad anatomy","bad hands","extra fingers","blurry","watermark","text"};
    private Button videoGenerate,videoType,videoModelButton,videoSave,videoImageButton,animateImage,videoPlay;
    private EditText videoPrompt,videoNegative,videoWidth,videoHeight,videoFrames,videoFps,videoSteps,videoCfg,videoSeed;
    private TextView videoHint,videoResultInfo;
    private ImageView videoSourcePreview;
    private VideoView videoView;
    private Bitmap videoSource;
    private File videoFile;
    private String videoModel=WAN22;
    private static final String WAN14="Wan-AI/Wan2.2-T2V-A14B-Diffusers",WAN14I="Wan-AI/Wan2.2-I2V-A14B-Diffusers",COG="THUDM/CogVideoX-5b",COGI="THUDM/CogVideoX-5b-I2V";
    private volatile boolean videoJob=false;
    private String currentPage="home",plan="未認証",activeGpu="",textModel="Qwen/Qwen2.5-0.5B-Instruct",imageModel="stabilityai/sd-turbo",textDraft="",imageDraft="";
    private long runtimeStart=0, deliveredGen=-1;
    private final JSONArray conversation=new JSONArray();
    private String chatModel="",chatSystem="",pendingPrompt="";
    private volatile boolean chatPending=false;
    private final Handler clock=new Handler(Looper.getMainLooper());
    private final Runnable timer=new Runnable(){public void run(){checkIdleRelease();if(foreground){refreshRuntimeInfo();renderLoadProgress();if("home".equals(currentPage)&&dailyValue!=null&&budgetDate.length()>0)renderDailyBudget();}if((foreground||executing||transferRequested)&&!token.isEmpty()&&!balanceError.equals("HTTP 401")&&!balanceError.equals("HTTP 403")&&SystemClock.elapsedRealtime()-balanceAttempt>=60000)loadBalance(false);clock.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle b){
        setTheme(R.style.StudioTheme);super.onCreate(b);
        if(b!=null){pendingStorageId=b.getString("storageId","");pendingStorageUrl=b.getString("storageUrl","");pendingStorageName=b.getString("storageName","");}
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        logBuffer.append(compactTraceLog(getPreferences(0).getString("savedExecutionLog","")));logBuffer.append("\nUI revision 83\n");restoreHfCredential();blindMode=getPreferences(0).getBoolean("blindMode.v1",false);try{JSONObject pending=new JSONObject(getPreferences(0).getString(PENDING,"{}"));JSONObject work=pending.optJSONObject("work");if(isBlind(work))pendingBlindId=work.optString("id");}catch(Exception ignored){}
        renewalDay=Math.max(1,Math.min(31,getPreferences(0).getInt("renewalDay",4)));
        gpuPolicy=Math.max(0,Math.min(2,getPreferences(0).getInt("gpuPolicy",1)));releasePolicy=getPreferences(0).getInt("releasePolicy",5);
        runtime=getPreferences(0).getString("runtime","");useSessionApi=getPreferences(0).getBoolean("useSessionApi",false);sessionGpu=getPreferences(0).getString("sessionGpu","");sessionShape=getPreferences(0).getString("sessionShape","");
        runtimeStart=getPreferences(0).getLong("runtimeStart",0);
        activeGpu=getPreferences(0).getString("activeGpu","");
        videoModel=getPreferences(0).getString("videoModel.v1",WAN22);textModel=getPreferences(0).getString("textModel",textModel); imageModel=getPreferences(0).getString("imageModel",imageModel);imageDraft=getPreferences(0).getString("imageDraft.v2","");imageSourcePath=getPreferences(0).getString("imageSource.v2","");imageMaskPath=getPreferences(0).getString("imageMask.v2","");imageEditMode=getPreferences(0).getString("imageEditMode.v2","normal");imageRegionPrompt=getPreferences(0).getString("regionPrompt.v1","");regionUseBase=getPreferences(0).getBoolean("regionUseBase.v1",false);imageRefPath=getPreferences(0).getString("imageRef.v1","");imageRefType=getPreferences(0).getString("imageRefType.v1","style");imageRefScale=getPreferences(0).getFloat("imageRefScale.v1",0.55f);
        LinearLayout shell=new LinearLayout(this);shellRoot=shell;shell.setOrientation(LinearLayout.VERTICAL);shell.setBackgroundColor(BG);shell.setFocusableInTouchMode(true);
        shell.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));boolean keyboard=insets.isVisible(WindowInsets.Type.ime());if(bottomNav!=null)bottomNav.setVisibility(keyboard?View.GONE:View.VISIBLE);if(bottomRule!=null)bottomRule.setVisibility(keyboard?View.GONE:View.VISIBLE);}
            else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout bar=column();globalBar=bar;bar.setPadding(dp(16),dp(6),dp(16),dp(8));bar.setBackgroundColor(BG);
        LinearLayout brand=row();brand.setGravity(Gravity.CENTER_VERTICAL);TextView logo=label(brand,"Colab Studio",23);logo.setTypeface(null,android.graphics.Typeface.BOLD);logo.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));quickGpu=button(brand,"GPU",v->{if(!runtime.isEmpty()&&!token.isEmpty()&&!busy)confirmRelease();else showPage("runtime");});quickGpu.setTextSize(12);LinearLayout.LayoutParams quickParams=new LinearLayout.LayoutParams(-2,-2);quickParams.leftMargin=dp(12);quickGpu.setLayoutParams(quickParams);quickGpu.setSingleLine(true);bar.addView(brand);
        status=label(bar,runtime.isEmpty()?"未接続":"GPUの状態を確認してください",12);status.setTextColor(MUTED);status.setMaxLines(2);status.setLineSpacing(dp(2),1f);status.setEllipsize(android.text.TextUtils.TruncateAt.END);shell.addView(bar);
        host=new FrameLayout(this);host.setClipChildren(true);host.setClipToPadding(true);shell.addView(host,new LinearLayout.LayoutParams(-1,0,1));
        buildHome();buildStudioChooser();buildGeneration();buildVideo();buildLibrary();buildWorks();buildRuntime();for(String key:new String[]{"home","gen","video","library","works","runtime"})spaceRowChildren(pages.get(key));
        LinearLayout bottom=row();bottomNav=bottom;bottom.setPadding(dp(12),dp(6),dp(12),dp(6));bottom.setBackground(round(BG,0,0));
        for(String[] item:new String[][]{{"home","ホーム"},{"gen","生成"},{"library","モデル"},{"works","作品"},{"runtime","GPU"}}){
            final String key=item[0];Button x=button(bottom,item[1],v->showPage(key));x.setTextSize(11);x.setMinHeight(dp(58));x.setMinimumHeight(dp(58));x.setPadding(dp(3),dp(6),dp(3),dp(5));setButtonGlyph(x,navGlyph(key),true);LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(0,-2,1);np.setMargins(dp(2),0,dp(2),0);x.setLayoutParams(np);x.setSingleLine(true);nav.put(key,x);
        }
        bottomRule=new View(this);bottomRule.setBackgroundColor(LINE);shell.addView(bottomRule,new LinearLayout.LayoutParams(-1,dp(1)));shell.addView(bottom);setContentView(shell);shell.requestFocus();shell.requestApplyInsets();showPage(getIntent().getBooleanExtra("studio_notification_result",false)?"works":"home");getIntent().removeExtra("studio_notification_result");update();clock.post(timer);
    }
    private String navGlyph(String key){switch(key){case "home":return "home";case "gen":return "spark";case "library":return "layers";case "works":return "image";default:return "gpu";}}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.GradientDrawable round(int color,int radius,int stroke){android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.TOP);l.setBaselineAligned(false);return l;}
    private int pageColor(String key){switch(key){case "video":return VIDEO_ORANGE;case "library":return 0xff087e83;case "works":return 0xff526477;case "runtime":return 0xff147b64;case "work":return imageMode?PURPLE:GREEN;default:return GREEN;}}
    private int tintFor(View v){for(View x=v;x!=null;){Object tag=x.getTag();if(tag instanceof String&&((String)tag).startsWith("studio-theme:"))return pageColor(((String)tag).substring(13));if(tag instanceof Integer&&((Integer)tag)==PURPLE&&x==imageWorkspace)return PURPLE;android.view.ViewParent parent=x.getParent();x=parent instanceof View?(View)parent:null;}return pageColor(currentPage);}
    private int softTint(int color){return Color.rgb((int)(Color.red(color)*.12+255*.88),(int)(Color.green(color)*.12+255*.88),(int)(Color.blue(color)*.12+255*.88));}
    private void softButton(Button b,int color){b.setTextColor(color);b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000),round(softTint(color),12,0),null));}
    private LinearLayout page(String key){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(true);scroll.setVerticalScrollBarEnabled(false);LinearLayout l=column();l.setTag("studio-theme:"+key);l.setPadding(dp(16),dp(14),dp(16),dp(28));l.setFocusableInTouchMode(true);l.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);scroll.addView(l);host.addView(scroll,new FrameLayout.LayoutParams(-1,-1));pages.put(key,scroll);return l;}
    private LinearLayout card(LinearLayout parent,int color){LinearLayout l=column();l.setPadding(dp(16),dp(16),dp(16),dp(16));l.setBackground(round(STUDIO_PANEL,20,0));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(14);parent.addView(l,p);return l;}
    private TextView label(LinearLayout root,String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(INK);t.setPadding(0,dp(3),0,dp(4));t.setLineSpacing(dp(1),1f);t.setIncludeFontPadding(true);root.addView(t);return t;}
    private TextView title(LinearLayout root,String s,int size){TextView t=label(root,s,size);t.setTypeface(null,Typeface.BOLD);return t;}
    private TextView caption(LinearLayout root,String s){TextView t=label(root,s,12);t.setTextColor(MUTED);return t;}
    private EditText field(LinearLayout root,String hint,String value){EditText e=new EditText(this);e.setHint(hint);e.setText(value);e.setTextSize(15);e.setTextColor(INK);e.setHintTextColor(MUTED);e.setPadding(dp(13),dp(11),dp(13),dp(11));e.setBackground(round(0xffffffff,12,LINE));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(10);root.addView(e,p);return e;}
    private EditText numeric(LinearLayout root,String hint,String value,boolean decimal){caption(root,hint);EditText e=field(root,hint,value);e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_SIGNED|(decimal?InputType.TYPE_NUMBER_FLAG_DECIMAL:0));return e;}
    private Button button(LinearLayout root,String s,View.OnClickListener l){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextSize(14);b.setStateListAnimator(null);b.setElevation(0);b.setBackgroundTintList(null);b.setMinWidth(0);b.setMinimumWidth(0);b.setIncludeFontPadding(true);b.setMinHeight(dp(46));b.setMinimumHeight(dp(46));b.setPadding(dp(12),dp(7),dp(12),dp(7));softButton(b,tintFor(root));b.setOnClickListener(l);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);root.addView(b,p);return b;}
    private void spaceRowChildren(View view){if(!(view instanceof ViewGroup))return;ViewGroup group=(ViewGroup)view;if(group instanceof LinearLayout&&((LinearLayout)group).getOrientation()==LinearLayout.HORIZONTAL){for(int i=0;i<group.getChildCount()-1;i++){View child=group.getChildAt(i);ViewGroup.LayoutParams raw=child.getLayoutParams();if(raw instanceof LinearLayout.LayoutParams){LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)raw;if(lp.weight>0&&(child instanceof Button||child instanceof LinearLayout)&&lp.rightMargin==0&&lp.getMarginEnd()==0){lp.rightMargin=dp(6);child.setLayoutParams(lp);}}}}for(int i=0;i<group.getChildCount();i++)spaceRowChildren(group.getChildAt(i));}
    private void primary(Button b){accent(b,tintFor(b));}
    private void accent(Button b,int color){b.setTextColor(0xffffffff);b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff),round(color,13,0),null));}
    private void enabled(Button b,boolean on){if(b==null)return;if(b.isEnabled()!=on)b.setEnabled(on);float a=on?1f:.42f;if(b.getAlpha()!=a)b.setAlpha(a);}
    private void textIfChanged(TextView v,CharSequence text){if(v!=null&&!android.text.TextUtils.equals(v.getText(),text))v.setText(text);}
    private void visibilityIfChanged(View v,int value){if(v!=null&&v.getVisibility()!=value)v.setVisibility(value);}
    private void tile(LinearLayout parent,String name,String sub,int color,int kind,Runnable action){
        LinearLayout t=column();t.setPadding(dp(16),dp(17),dp(16),dp(17));t.setGravity(Gravity.TOP);t.setMinimumHeight(dp(112));t.setClipChildren(false);t.setClipToPadding(false);
        t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22ffffff),round(color,22,0),null));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMargins(kind==0?0:dp(4),dp(2),kind==2?0:dp(4),dp(12));parent.addView(t,lp);
        View icon=new View(this){final Paint paint=new Paint(3);@Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);canvas.save();canvas.scale(getWidth()/40f,getHeight()/40f);paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2.3f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
            if(kind==2){canvas.drawRoundRect(4,7,36,33,5,5,paint);Path play=new Path();play.moveTo(16,13);play.lineTo(26,20);play.lineTo(16,27);play.close();canvas.drawPath(play,paint);}
            else if(kind==1){canvas.drawRoundRect(4,5,36,34,5,5,paint);canvas.drawCircle(14,14,3,paint);Path path=new Path();path.moveTo(6,29);path.lineTo(15,22);path.lineTo(21,27);path.lineTo(29,17);path.lineTo(35,23);canvas.drawPath(path,paint);}
            else{canvas.drawRoundRect(4,5,36,30,7,7,paint);Path path=new Path();path.moveTo(12,30);path.lineTo(12,36);path.lineTo(21,30);canvas.drawPath(path,paint);canvas.drawLine(12,14,28,14,paint);canvas.drawLine(12,21,23,21,paint);}canvas.restore();
        }};
        t.addView(icon,new LinearLayout.LayoutParams(dp(36),dp(36)));
        TextView heading=title(t,name,18);heading.setTextColor(Color.WHITE);heading.setPadding(0,dp(13),0,dp(3));if(!sub.isEmpty()){TextView hint=label(t,sub,12);hint.setTextColor(0xfff2f3ff);}t.setOnClickListener(v->action.run());
    }
    private void buildHome(){
        LinearLayout p=page("home");
        LinearLayout balance=card(p,0xfff4f7ff);LinearLayout bh=row();bh.setGravity(Gravity.CENTER_VERTICAL);balance.addView(bh);bh.addView(new StudioIconView("wallet",GREEN),new LinearLayout.LayoutParams(dp(24),dp(24)));TextView bl=title(bh,"CU残高",16);bl.setPadding(dp(8),dp(3),0,dp(4));bl.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));homePlan=caption(bh,"未認証");
        balanceValue=title(balance,"— CU",32);balanceValue.setTextColor(GREEN);
        balanceDetails=caption(balance,"消費速度・セッション数");balanceUpdated=caption(balance,"Googleでログインすると取得を試みます");
        View rule=new View(this);rule.setBackgroundColor(0xffdce5fb);LinearLayout.LayoutParams ruleLp=new LinearLayout.LayoutParams(-1,dp(1));ruleLp.topMargin=dp(10);ruleLp.bottomMargin=dp(9);balance.addView(rule,ruleLp);
        LinearLayout dailyHead=row();dailyHead.setGravity(Gravity.CENTER_VERTICAL);balance.addView(dailyHead);TextView dailyLabel=title(dailyHead,"今日のCU目安",15);dailyLabel.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));renewalButton=button(dailyHead,"毎月4日",v->chooseRenewalDay());renewalButton.setTextSize(12);renewalButton.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        dailyValue=title(balance,"— CU",24);dailyValue.setTextColor(GREEN);dailyBudgetBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);dailyBudgetBar.setMax(1000);dailyBudgetBar.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));dailyBudgetBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffdce3f6));LinearLayout.LayoutParams meterLp=new LinearLayout.LayoutParams(-1,dp(8));meterLp.setMargins(0,dp(5),0,dp(10));balance.addView(dailyBudgetBar,meterLp);dailyDetail=caption(balance,"残高取得後に計算します");studioGap(balance,6);
        LinearLayout ba=row();balance.addView(ba);balanceRefresh=button(ba,"更新",v->{if(token.isEmpty()||balanceError.equals("HTTP 401")||balanceError.equals("HTTP 403"))authorize();else loadBalance(true);});primary(balanceRefresh);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(0,-2,1);bp.rightMargin=dp(8);balanceRefresh.setLayoutParams(bp);
        balanceWeb=button(ba,"公式Colab",v->openColab());balanceWeb.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));setStudioButtonIcon(balanceRefresh,"reset");setStudioButtonIcon(balanceWeb,"external");
        LinearLayout actions=row();actions.setClipChildren(false);actions.setClipToPadding(false);p.addView(actions,new LinearLayout.LayoutParams(-1,-2));tile(actions,"文章","",GREEN,0,()->openMode(false));tile(actions,"画像","",PURPLE,1,()->openMode(true));tile(actions,"動画","",VIDEO_ORANGE,2,()->openVideo());
        Button models=button(p,"モデルを探す　›",v->showPage("library"));models.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);setStudioButtonIcon(models,"search");
        LinearLayout gpuCard=card(p,BG);LinearLayout head=row();head.setGravity(Gravity.CENTER_VERTICAL);gpuCard.addView(head);head.addView(new StudioIconView("gpu",pageColor("runtime")),new LinearLayout.LayoutParams(dp(24),dp(24)));TextView heading=title(head,"GPU",17);heading.setPadding(dp(8),dp(3),0,dp(4));heading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));homeGpu=label(head,"未接続",14);
        homeConnect=button(gpuCard,"Googleでログイン",v->{if(token.isEmpty())authorize();else showPage("runtime");});homeConnect.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));caption(p,"UI revision 82");
    }
    private void openColab(){try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://colab.research.google.com/")));}catch(Exception e){toast("ブラウザを開けませんでした");}}
    private void resetBalance(){budgetAccount="";budgetDate="";budgetOpening=Double.NaN;budgetTarget=Double.NaN;budgetEstimate=0;budgetSampleAt=0;budgetSampleRate=0;cuBalance=Double.NaN;cuRate=Double.NaN;sessionCount=-1;balanceAt=0;balanceError="";balanceLoading=false;renderBalance();}
    private void renderBalance(){
        if(balanceValue==null)return;
        balanceValue.setText(Double.isFinite(cuBalance)?String.format(Locale.US,"%,.2f CU",cuBalance):"— CU");
        balanceDetails.setText(Double.isFinite(cuRate)&&sessionCount>=0?String.format(Locale.US,"%.2f CU/時  ·  セッション %d件",cuRate,sessionCount):"消費速度・セッション数：未取得");
        String last=balanceAt>0?"取得 "+new java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date(balanceAt)):"";
        balanceUpdated.setText(balanceLoading?"更新中…":!balanceError.isEmpty()?(last.isEmpty()?"取得できません":last+" · 更新失敗")+"（公式Colabで確認）":!last.isEmpty()?last:token.isEmpty()?"Googleでログインしてください":"残高を更新してください");
        boolean needsAuth=token.isEmpty()||balanceError.equals("HTTP 401")||balanceError.equals("HTTP 403");balanceRefresh.setText(balanceLoading?"更新中…":needsAuth?(token.isEmpty()?"ログイン":"再認証"):"更新");enabled(balanceRefresh,!balanceLoading&&!authPending&&(!needsAuth||(!busy&&!executing)));renderDailyBudget();
    }
    private java.time.LocalDate nextRenewal(java.time.LocalDate today){
        java.time.YearMonth m=java.time.YearMonth.from(today);
        java.time.LocalDate next=m.atDay(Math.min(renewalDay,m.lengthOfMonth()));
        if(!next.isAfter(today)){m=m.plusMonths(1);next=m.atDay(Math.min(renewalDay,m.lengthOfMonth()));}
        return next;
    }
    private long budgetDays(java.time.LocalDate today){return Math.max(1,java.time.temporal.ChronoUnit.DAYS.between(today,nextRenewal(today)));}
    private void chooseRenewalDay(){
        NumberPicker picker=new NumberPicker(this);picker.setMinValue(1);picker.setMaxValue(31);picker.setValue(renewalDay);picker.setWrapSelectorWheel(false);
        LinearLayout content=column();content.setPadding(dp(20),dp(8),dp(20),dp(8));caption(content,"次回のCU付与日を予算計算の目安にします。実際の付与日はGoogle側で確認してください。");content.addView(picker);
        new StudioDialogBuilder(this).setTitle("毎月のCU補充日（目安）").setView(content).setNegativeButton("取消",null).setPositiveButton("保存",(d,w)->{renewalDay=picker.getValue();getPreferences(0).edit().putInt("renewalDay",renewalDay).apply();if(Double.isFinite(budgetOpening)){budgetTarget=Math.max(0,budgetOpening)/budgetDays(java.time.LocalDate.now());budgetRenewalDay=renewalDay;storeBudget();}renderDailyBudget();}).show();
    }
    private String identifyBudgetAccount(String access){
        try{
            Request req=new Request.Builder().url("https://www.googleapis.com/oauth2/v2/userinfo").header("Authorization","Bearer "+access).header("Accept","application/json").build();
            try(Response res=balanceHttp.newBuilder().callTimeout(5,TimeUnit.SECONDS).build().newCall(req).execute()){
                if(!res.isSuccessful()||res.body()==null)return "";
                JSONObject v=new JSONObject(res.body().string());String id=v.optString("id",v.optString("email",""));if(id.isEmpty())return "";
                byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return android.util.Base64.encodeToString(digest,android.util.Base64.NO_WRAP|android.util.Base64.URL_SAFE);
            }
        }catch(Exception ignored){return "";}
    }
    private String budgetKey(){return "dailyBudget.v1."+budgetAccount;}
    private void storeBudget(){
        if(budgetAccount.isEmpty()||!Double.isFinite(budgetOpening)||!Double.isFinite(budgetTarget))return;
        try{getPreferences(0).edit().putString(budgetKey(),obj("date",budgetDate,"opening",budgetOpening,"target",budgetTarget,"renewalDay",budgetRenewalDay,"estimate",budgetEstimate).toString()).apply();}catch(Exception ignored){}
    }
    private void updateDailyBudget(double amount,double rate,int count){
        java.time.LocalDate today=java.time.LocalDate.now();String date=today.toString();
        if(!date.equals(budgetDate)){
            budgetDate=date;budgetOpening=amount;budgetTarget=Math.max(0,amount)/budgetDays(today);budgetRenewalDay=renewalDay;budgetEstimate=0;budgetSampleAt=0;budgetSampleRate=0;
            if(!budgetAccount.isEmpty())try{
                JSONObject saved=new JSONObject(getPreferences(0).getString(budgetKey(),""));
                if(date.equals(saved.optString("date"))){double opening=saved.getDouble("opening"),target=saved.getDouble("target");if(Double.isFinite(opening)&&Double.isFinite(target)&&opening>=0&&target>=0){budgetOpening=opening;budgetTarget=saved.optInt("renewalDay")==renewalDay?target:opening/budgetDays(today);budgetEstimate=Math.max(0,saved.optDouble("estimate",0));}}
            }catch(Exception ignored){}
        }
        long now=SystemClock.elapsedRealtime();if(budgetSampleAt>0)budgetEstimate+=budgetSampleRate*Math.min(90000L,Math.max(0,now-budgetSampleAt))/3600000d;
        budgetEstimate=Math.max(budgetEstimate,Math.max(0,budgetOpening-amount));budgetSampleAt=now;budgetSampleRate=count>0?rate:0;storeBudget();
    }
    private void renderDailyBudget(){
        if(dailyValue==null)return;
        textIfChanged(renewalButton,"毎月"+renewalDay+"日");
        java.time.LocalDate today=java.time.LocalDate.now();
        if(!Double.isFinite(cuBalance)||!Double.isFinite(budgetTarget)||!today.toString().equals(budgetDate)){
            textIfChanged(dailyValue,"— CU");if(dailyBudgetBar!=null)dailyBudgetBar.setProgress(0);textIfChanged(dailyDetail,"残高取得後に計算します");return;
        }
        double actual=Math.max(0,budgetOpening-cuBalance),estimated=budgetEstimate+(budgetSampleAt>0?budgetSampleRate*Math.min(90000L,Math.max(0,SystemClock.elapsedRealtime()-budgetSampleAt))/3600000d:0);double spent=Math.max(actual,estimated),remaining=Math.max(0,budgetTarget-spent);
        textIfChanged(dailyValue,String.format(Locale.US,"%.2f / %.2f CU",remaining,budgetTarget));if(dailyBudgetBar!=null){dailyBudgetBar.setProgress((int)Math.round(budgetTarget>0?1000*remaining/budgetTarget:0));String description="今日の残りCU "+String.format(Locale.US,"%.2f",remaining);if(!android.text.TextUtils.equals(dailyBudgetBar.getContentDescription(),description))dailyBudgetBar.setContentDescription(description);}
        java.time.LocalDate next=nextRenewal(today);
        textIfChanged(dailyDetail,String.format(Locale.US,"残り / 今日の目安 · %d/%dまで%d日\n使用 %.2f CU（うち暫定 %.2f）・残高反映 %.2f CU",next.getMonthValue(),next.getDayOfMonth(),budgetDays(today),spent,Math.max(0,spent-actual),actual)+(balanceError.isEmpty()?"":" · 更新失敗"));
    }
    private void loadBalance(boolean manualRefresh){
        if(balanceLoading||token.isEmpty()||isDestroyed()||(!manualRefresh&&(balanceError.equals("HTTP 401")||balanceError.equals("HTTP 403"))))return;
        balanceAttempt=SystemClock.elapsedRealtime();balanceLoading=true;renderBalance();String requestToken=token;String knownAccount=budgetAccount;
        balanceWorker.execute(()->{
            try{
                Request req=new Request.Builder().url("https://colab.research.google.com/tun/m/ccu-info?authuser=0").header("Authorization","Bearer "+requestToken).header("Accept","application/json").header("X-Colab-Client-Agent","colab-cli").build();
                JSONObject obj;try(Response res=balanceHttp.newCall(req).execute()){
                    if(!res.isSuccessful()||res.body()==null)throw new IOException("HTTP "+res.code());
                    String raw=res.body().string().trim();if(raw.startsWith(")]}'")){int nl=raw.indexOf('\n');raw=nl>=0?raw.substring(nl+1).trim():raw.substring(4).trim();}
                    obj=new JSONObject(raw);
                }
                double amount=obj.getDouble("currentBalance"),rate=obj.getDouble("consumptionRateHourly");int count=obj.getInt("assignmentsCount");
                if(!Double.isFinite(amount)||!Double.isFinite(rate)||rate<0||count<0)throw new IOException("Invalid balance response");
                String account=knownAccount.isEmpty()?identifyBudgetAccount(requestToken):knownAccount;
                ui(()->{if(isDestroyed()||!requestToken.equals(token))return;if(!account.isEmpty()&&!account.equals(budgetAccount)){budgetAccount=account;budgetDate="";}cuBalance=amount;cuRate=rate;sessionCount=count;balanceAt=System.currentTimeMillis();balanceError="";balanceLoading=false;updateDailyBudget(amount,rate,count);renderBalance();});
            }catch(Exception e){String detail=e instanceof IOException?String.valueOf(e.getMessage()):e.getClass().getSimpleName();ui(()->{if(isDestroyed()||!requestToken.equals(token))return;boolean first=balanceError.isEmpty();balanceError=detail;balanceLoading=false;renderBalance();if(first||manualRefresh)note("CU残高取得失敗: "+detail);});}
        });
    }
    private void buildStudioChooser(){LinearLayout p=page("gen");title(p,"Studio",27);caption(p,"生成するものを選択");LinearLayout r=row();p.addView(r);tile(r,"文章","",GREEN,0,()->openMode(false));tile(r,"画像","",PURPLE,1,()->openMode(true));tile(r,"動画","",VIDEO_ORANGE,2,()->openVideo());}
    private void buildGeneration(){
        LinearLayout frame=column();frame.setTag("studio-theme:work");host.addView(frame,new FrameLayout.LayoutParams(-1,-1));pages.put("work",frame);ScrollView scroll=new ScrollView(this);chatWorkspace=scroll;scroll.setFillViewport(true);frame.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));LinearLayout p=column();p.setPadding(dp(14),dp(8),dp(14),dp(12));scroll.addView(p);LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);p.addView(heading);genTitle=title(heading,"Chat Studio",25);genTitle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));Button change=button(heading,"種類を変更",v->showPage("gen"));change.setTextSize(12);change.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));genHint=caption(p,"");genHint.setVisibility(View.GONE);
        LinearLayout tabs=row();p.addView(tabs);tabs.setVisibility(View.GONE);modeText=button(tabs,"文章",v->openMode(false));modeImage=button(tabs,"画像",v->openMode(true));LinearLayout.LayoutParams mt=new LinearLayout.LayoutParams(0,-2,1);mt.rightMargin=dp(5);mt.bottomMargin=dp(12);modeText.setLayoutParams(mt);LinearLayout.LayoutParams mi=new LinearLayout.LayoutParams(0,-2,1);mi.leftMargin=dp(5);mi.bottomMargin=dp(12);modeImage.setLayoutParams(mi);
        workBody=column();p.addView(workBody);LinearLayout mc=card(workBody,0xffffffff);workModelCard=mc;sectionHeading(mc,"モデル","layers");model=field(mc,"Hugging Face モデル ID",textModel);model.setVisibility(View.GONE);modelPicker=button(mc,textModel,v->chooseModel());modelPicker.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);modelSourceButton=button(mc,"取得元：Hugging Face（推奨）",v->chooseModelSource(model.getText().toString().trim()));modelSourceButton.setTextSize(12);
        workResultCard=column();workBody.addView(workResultCard);chatHistory=label(workResultCard,"",14);chatHistory.setTextIsSelectable(true);chatHistory.setVisibility(View.GONE);
        LinearLayout pc=card(workBody,0xffffffff);workPromptCard=pc;sectionHeading(pc,"入力内容","text");prompt=field(pc,"メッセージを入力","");prompt.setMinLines(3);prompt.setMaxLines(6);
        textOptions=column();pc.addView(textOptions);Button advanced=button(textOptions,"詳細設定　⌄",v->{});LinearLayout ta=column();ta.setVisibility(View.GONE);textOptions.addView(ta);advanced.setOnClickListener(v->ta.setVisibility(ta.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        systemPrompt=field(ta,"システムプロンプト（任意）","");temp=numeric(ta,"Temperature","0.7",true);tokens=numeric(ta,"最大生成トークン","512",false);button(ta,"会話をリセット",v->{if(executing)return;conversationReset();output.setText("");});
        LinearLayout imageGroup=column();pc.addView(imageGroup);imageOptions=imageGroup;initTagDictionary();
        LinearLayout promptHeader=row();pc.addView(promptHeader,0);promptHeader.setGravity(Gravity.CENTER_VERTICAL);imagePromptToggle=button(promptHeader,"描きたい内容　⌄",v->toggleImagePrompt());imagePromptToggle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));tagModeButton=button(promptHeader,"タグ入力",v->{if(workspaceLocked())return;tagMode=!tagMode;renderTags();});tagModeButton.setTextSize(12);tagModeButton.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));imagePromptSummary=caption(pc,"");imagePromptSummary.setVisibility(View.GONE);
        imagePromptPanel=column();imageGroup.addView(imagePromptPanel);tagChips=column();imagePromptPanel.addView(tagChips);imageTokenEstimate=caption(imagePromptPanel,"");
        tagSuggestions=row();HorizontalScrollView tagScroll=new HorizontalScrollView(this);tagSuggestionScroll=tagScroll;tagScroll.setHorizontalScrollBarEnabled(false);tagScroll.addView(tagSuggestions);imagePromptPanel.addView(tagScroll);
        prompt.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){if(imageMode&&!tagEditing){updatePromptSummary();}}public void afterTextChanged(android.text.Editable e){if(imageMode&&!tagEditing)prompt.post(()->{if(imageMode&&!tagEditing)renderTags();});}});
        LinearLayout presets=row();imagePromptPanel.addView(presets);Button parts=button(presets,"よく使うタグ",v->showPromptParts());parts.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));Button keep=button(presets,"タグを保存",v->savePromptPart());keep.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        qualityButton=button(imagePromptPanel,"品質タグ：オフ",v->{if(workspaceLocked())return;qualityTags=!qualityTags;renderTags();});button(imagePromptPanel,"タグを探す・分類から追加",v->browseTags());caption(imagePromptPanel,"描きたくない要素");negative=field(imagePromptPanel,"例：blurry, bad anatomy","");negative.setMaxLines(4);
        imageTools=column();imageGroup.addView(imageTools);
        LinearLayout quick=row();imageTools.addView(quick);quick.setVisibility(View.GONE);
        sourcePanel=column();imageTools.addView(sourcePanel);imageSourceButton=button(sourcePanel,"＋ 元画像を使う",v->chooseImageSource());
        imageSourcePreview=new ImageView(this);imageSourcePreview.setAdjustViewBounds(true);imageSourcePreview.setMaxHeight(dp(160));imageSourcePreview.setVisibility(View.GONE);sourcePanel.addView(imageSourcePreview,new LinearLayout.LayoutParams(-1,-2));
        imageStrength=field(sourcePanel,"元画像からの変化量","0.45");imageStrength.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);imageStrength.setVisibility(View.GONE);
        LinearLayout refs=row();imageTools.addView(refs);imageReferenceButton=button(refs,"＋ 参照画像",v->chooseReference());imageReferenceButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));imageLoraButton=button(refs,"＋ 追加モデル",v->manageLoras());imageLoraButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        imageReferencePreview=new ImageView(this);imageReferencePreview.setAdjustViewBounds(true);imageReferencePreview.setMaxHeight(dp(100));imageReferencePreview.setVisibility(View.GONE);imageTools.addView(imageReferencePreview,new LinearLayout.LayoutParams(-1,-2));
        button(imageTools,"キャラクター・絵柄の登録",v->showCharacterBook());
        LinearLayout ia=column();imageAdvanced=ia;ia.setVisibility(View.GONE);imageGroup.addView(ia);LinearLayout sizes=row();ia.addView(sizes);LinearLayout wl=column(),hl=column();sizes.setGravity(Gravity.TOP);LinearLayout.LayoutParams wp=new LinearLayout.LayoutParams(0,-2,1);wp.rightMargin=dp(6);sizes.addView(wl,wp);sizes.addView(hl,new LinearLayout.LayoutParams(0,-2,1));width=numeric(wl,"幅","512",false);height=numeric(hl,"高さ","512",false);steps=numeric(ia,"描き込み回数（Steps）","4",false);cfg=numeric(ia,"指示への忠実度（CFG）","0.0",true);seed=numeric(ia,"シード値（-1でランダム）","-1",false);imageSamplerButton=button(ia,"生成方式：自動　⌄",v->chooseSampler());button(ia,"Seedをランダムに戻す",v->seed.setText("-1"));button(ia,"推奨設定に戻す",v->{defaultImageSettings(model.getText().toString());saveImageSettings(model.getText().toString());});
        text=button(pc,"送信　↑",v->generate(false));primary(text);imageFooter=column();imageFooter.setPadding(dp(14),dp(6),dp(14),dp(8));imageFooter.setBackgroundColor(BG);frame.addView(imageFooter,new LinearLayout.LayoutParams(-1,-2));imageFooterStatus=caption(imageFooter,"");imageFooterStatus.setMaxLines(1);LinearLayout controls=row();imageFooter.addView(controls);imageRatioButton=button(controls,"画像サイズ　⌄",v->chooseImageRatio());imageRatioButton.setTextSize(12);imageRatioButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));imageCountButton=button(controls,"1枚　⌄",v->chooseImageCount());imageCountButton.setTextSize(12);imageCountButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));imageConfigButton=button(controls,"設定",v->showImageSettings());imageConfigButton.setTextSize(12);imageConfigButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));picture=button(imageFooter,"生成する",v->generate(true));accent(picture,PURPLE);imageStop=button(imageFooter,"生成を中断（GPUは維持）",v->interruptImage());imageStop.setVisibility(View.GONE);
        phase=caption(workResultCard,"");phase.setVisibility(View.GONE);output=label(workResultCard,"",16);output.setTextIsSelectable(true);output.setVisibility(View.GONE);output.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){output.setVisibility(s.length()==0?View.GONE:View.VISIBLE);}public void afterTextChanged(android.text.Editable e){}});imageEmpty=column();imageEmpty.setGravity(Gravity.CENTER);imageEmpty.setBackground(round(0xfff5f1fa,16,0));TextView empty=label(imageEmpty,"画像を生成してみましょう",14);empty.setTextColor(MUTED);workResultCard.addView(imageEmpty,new LinearLayout.LayoutParams(-1,dp(112)));image=new ImageView(this);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setMaxHeight(dp(410));image.setVisibility(View.GONE);workResultCard.addView(image,new LinearLayout.LayoutParams(-1,-2));image.setOnClickListener(v->showFullImage());LinearLayout resultActions=row();workResultCard.addView(resultActions);imageResultActions=resultActions;saveImage=button(resultActions,"画像を保存",v->saveCurrentImage());saveImage.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));saveImage.setVisibility(View.GONE);animateImage=button(resultActions,"動画にする",v->animateCurrentImage());animateImage.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));animateImage.setVisibility(View.GONE);
        imageSeedInfo=caption(workResultCard,"");imageSeedInfo.setVisibility(View.GONE);
        HorizontalScrollView hs=new HorizontalScrollView(this);imageHistoryScroll=hs;hs.setHorizontalScrollBarEnabled(false);imageThumbs=row();hs.addView(imageThumbs);workResultCard.addView(hs);
        LinearLayout editActions=row();workResultCard.addView(editActions);variationButton=button(editActions,"似た画像",v->makeVariation());variationButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));variationButton.setVisibility(View.GONE);restoreImageButton=button(editActions,"設定を使う",v->showRestoreMenu());restoreImageButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));restoreImageButton.setVisibility(View.GONE);LinearLayout tools=row();workResultCard.addView(tools);imageFavorite=button(tools,"☆",v->toggleSelectedFavorite());imageFavorite.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));imageEditButton=button(tools,"部分修正",v->openMaskEditor());imageEditButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,2));imageMore=button(tools,"その他",v->showImageActions());imageMore.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));for(Button b:new Button[]{imageFavorite,imageEditButton,imageMore})b.setVisibility(View.GONE);
        worksButton=button(p,"作品ライブラリ　›",v->showPage("works"));button(p,"実行ログ",v->showLogs());buildCompactImageWorkspace(frame);setMode(false);
    }
    private void detach(View v){if(v.getParent() instanceof ViewGroup)((ViewGroup)v.getParent()).removeView(v);}
    private void compactButton(Button b,int height){b.setTextSize(12);b.setMinHeight(0);b.setMinimumHeight(0);b.setPadding(dp(8),0,dp(8),0);b.setSingleLine(true);b.setEllipsize(android.text.TextUtils.TruncateAt.END);b.setIncludeFontPadding(false);b.setGravity(Gravity.CENTER);b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x14000000),round(0xfff5f4f7,10,0),null));}
    private void addCompactAction(LinearLayout row,Button b,float weight){detach(b);compactButton(b,40);b.setTextColor(PURPLE);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),weight);lp.rightMargin=dp(4);row.addView(b,lp);}
    private static final int STUDIO_PANEL=0xfff5f4f7,STUDIO_ACCENT=0xffeee6fd,STUDIO_MUTED=0xff746d80;
    private TextView studioText(LinearLayout parent,String value,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setIncludeFontPadding(false);if(bold)t.setTypeface(null,Typeface.BOLD);parent.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private void studioGap(LinearLayout parent,int height){parent.addView(new View(this),new LinearLayout.LayoutParams(-1,dp(height)));}
    private TextView studioLink(LinearLayout parent,String label,Runnable action){TextView t=studioText(parent,label,12,PURPLE,true);t.setGravity(Gravity.CENTER);t.setPadding(dp(8),dp(7),dp(8),dp(7));t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x188246f5),round(0x00ffffff,8,0),null));t.setOnClickListener(v->{if(!imageDraftLocked())action.run();});studioMutable.add(t);return t;}
    private LinearLayout studioLabeledRow(LinearLayout parent,String label){LinearLayout r=row();r.setGravity(Gravity.CENTER_VERTICAL);parent.addView(r,new LinearLayout.LayoutParams(-1,-2));TextView name=studioText(r,label,14,INK,true);name.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));return r;}
    private void sectionHeading(LinearLayout parent,String name,String icon){LinearLayout h=row();h.setGravity(Gravity.CENTER_VERTICAL);parent.addView(h);h.addView(new StudioIconView(icon,tintFor(parent)),new LinearLayout.LayoutParams(dp(21),dp(21)));TextView t=studioText(h,name,17,INK,true);t.setPadding(dp(8),0,0,0);t.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));studioGap(parent,10);}
    private void pageHeading(LinearLayout p,String name,String hint,String icon){LinearLayout h=row();h.setGravity(Gravity.CENTER_VERTICAL);p.addView(h);int color=tintFor(p);StudioIconView mark=new StudioIconView(icon,color);mark.setBackground(round(softTint(color),12,0));mark.setPadding(dp(9),dp(9),dp(9),dp(9));h.addView(mark,new LinearLayout.LayoutParams(dp(36),dp(36)));LinearLayout labels=column();labels.setPadding(dp(10),0,0,0);h.addView(labels,new LinearLayout.LayoutParams(0,-2,1));studioText(labels,name,24,INK,true);studioText(labels,hint,12,STUDIO_MUTED,false);studioGap(p,16);}
    private LinearLayout studioSection(String name,String icon,Runnable reset){
        LinearLayout section=column();section.setPadding(dp(14),dp(14),dp(14),dp(14));section.setBackground(round(STUDIO_PANEL,18,0));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);studioBody.addView(section,lp);
        LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);section.addView(header);header.addView(new StudioIconView(icon,PURPLE),new LinearLayout.LayoutParams(dp(21),dp(21)));TextView heading=studioText(header,name,17,INK,true);heading.setPadding(dp(8),0,0,0);heading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));if(reset!=null){TextView r=studioLink(header,"リセット",reset);r.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(34)));}studioGap(section,10);return section;
    }
    private void studioLine(LinearLayout parent){View line=new View(this);line.setBackgroundColor(0xffe5e1eb);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1));lp.topMargin=dp(12);lp.bottomMargin=dp(12);parent.addView(line,lp);}
    private void buildCompactImageWorkspace(LinearLayout frame){
        imageWorkspace=column();imageWorkspace.setTag(PURPLE);imageWorkspace.setPadding(dp(12),dp(5),dp(12),0);frame.addView(imageWorkspace,1,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);imageWorkspace.addView(header);
        Button back=button(header,"‹",v->showPage("gen"));compactButton(back,42);back.setTextSize(25);back.setContentDescription("生成の種類を変更");back.setLayoutParams(new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout modelHeader=column();modelHeader.setPadding(dp(10),0,dp(8),0);header.addView(modelHeader,new LinearLayout.LayoutParams(0,-2,1));studioText(modelHeader,"IMAGE STUDIO",10,STUDIO_MUTED,true);
        compactModel=button(modelHeader,"モデルを選ぶ　⌄",v->chooseModel());compactButton(compactModel,30);compactModel.setTextSize(15);compactModel.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);compactModel.setPadding(0,0,0,0);compactModel.setBackgroundColor(Color.TRANSPARENT);compactModel.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(30)));
        compactGpu=button(header,"GPU",v->showPage("runtime"));compactButton(compactGpu,42);compactGpu.setTextColor(PURPLE);compactGpu.setLayoutParams(new LinearLayout.LayoutParams(dp(70),dp(42)));
        studioScroll=new ScrollView(this);studioScroll.setFillViewport(false);studioScroll.setVerticalScrollBarEnabled(false);studioScroll.setFocusableInTouchMode(true);imageWorkspace.addView(studioScroll,new LinearLayout.LayoutParams(-1,0,1));studioBody=column();studioBody.setPadding(0,dp(10),0,dp(8));studioScroll.addView(studioBody,new ScrollView.LayoutParams(-1,-2));
        imageCanvas=new FrameLayout(this);imageCanvas.setBackground(round(0xfff0eef4,16,0));imageCanvas.setClipToOutline(true);LinearLayout.LayoutParams canvasLp=new LinearLayout.LayoutParams(-1,dp(170));canvasLp.bottomMargin=dp(8);studioBody.addView(imageCanvas,canvasLp);
        detach(imageEmpty);imageEmpty.removeAllViews();imageEmpty.setBackgroundColor(Color.TRANSPARENT);imageEmpty.setGravity(Gravity.CENTER);normalEmptyGlyph=new StudioIconView("image",0xffa29aaf);imageEmpty.addView(normalEmptyGlyph,new LinearLayout.LayoutParams(dp(46),dp(46)));blindEmptyGlyph=new StudioIconView("lock",PURPLE);imageEmpty.addView(blindEmptyGlyph,new LinearLayout.LayoutParams(dp(46),dp(46)));blindEmptyGlyph.setVisibility(View.GONE);TextView emptyText=studioText(imageEmpty,"生成した画像がここに表示されます",12,STUDIO_MUTED,false);blindEmptyText=emptyText;emptyText.setGravity(Gravity.CENTER);imageCanvas.addView(imageEmpty,new FrameLayout.LayoutParams(-1,-1));
        detach(image);image.setAdjustViewBounds(false);image.setMaxHeight(Integer.MAX_VALUE);image.setScaleType(ImageView.ScaleType.FIT_CENTER);imageCanvas.addView(image,new FrameLayout.LayoutParams(-1,-1));
        compactActions=row();compactActions.setGravity(Gravity.CENTER_VERTICAL);studioBody.addView(compactActions);addCompactAction(compactActions,imageFavorite,.65f);imageFavorite.setTextSize(20);imageFavorite.setContentDescription("お気に入り");addCompactAction(compactActions,variationButton,1.2f);setStudioButtonIcon(variationButton,"shuffle");compactEdit=button(compactActions,"編集",v->showImageActions());addCompactAction(compactActions,compactEdit,1f);setStudioButtonIcon(compactEdit,"edit");addCompactAction(compactActions,restoreImageButton,1.45f);setStudioButtonIcon(restoreImageButton,"copy");
        blindActions=row();blindActions.setGravity(Gravity.CENTER_VERTICAL);studioBody.addView(blindActions);blindShareButton=button(blindActions,"ZIPを共有",v->shareBlindBatch(readWork(selectedWork)));addCompactAction(blindActions,blindShareButton,1.25f);accent(blindShareButton,PURPLE);blindRevealButton=button(blindActions,"自分で見る",v->confirmRevealBlind(readWork(selectedWork),null));addCompactAction(blindActions,blindRevealButton,1f);blindDeleteButton=button(blindActions,"削除",v->confirmDeleteBlind(readWork(selectedWork),null));addCompactAction(blindActions,blindDeleteButton,.7f);blindActions.setVisibility(View.GONE);
        detach(imageHistoryScroll);LinearLayout.LayoutParams historyLp=new LinearLayout.LayoutParams(-1,dp(58));historyLp.topMargin=dp(5);historyLp.bottomMargin=dp(10);studioBody.addView(imageHistoryScroll,historyLp);imageHistoryScroll.setVisibility(View.GONE);studioGap(studioBody,6);
        LinearLayout composition=studioSection("モデル構成","layers",()->resetComponentChoices());
        studioComponentSummary=studioText(composition,"自動構成",13,STUDIO_MUTED,false);
        TextView componentLink=studioLink(composition,"テキストエンコーダー・VAEを変更　›",()->showComponentChoices());componentLink.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        LinearLayout textArea=studioSection("プロンプト","text",()->resetStudio("prompt"));
        LinearLayout basePromptHeader=row();basePromptHeader.setGravity(Gravity.CENTER_VERTICAL);textArea.addView(basePromptHeader);TextView basePromptTitle=studioText(basePromptHeader,"プロンプト 1",13,INK,true);basePromptTitle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));studioLink(basePromptHeader,"クリア",()->{prompt.setText("");rememberDraft();});studioPromptHost=column();textArea.addView(studioPromptHost);chatPromptParent=(ViewGroup)prompt.getParent();chatPromptIndex=chatPromptParent.indexOfChild(prompt);chatPromptParams=prompt.getLayoutParams();
        detach(tagSuggestionScroll);textArea.addView(tagSuggestionScroll,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout promptTools=row();promptTools.setGravity(Gravity.CENTER_VERTICAL);textArea.addView(promptTools);compactPrompt=button(promptTools,"＋ タグ",v->browseTags(prompt));compactButton(compactPrompt,36);compactPrompt.setTextColor(PURPLE);compactPrompt.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));
        TextView saved=studioLink(promptTools,"呼び出す",()->showPromptPresets(false));saved.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));TextView tagEdit=studioLink(promptTools,"タグ編集",()->showStudioTagEdit());tagEdit.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));TextView saveTags=studioLink(promptTools,"保存",()->savePromptPreset(false));saveTags.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),.75f));
        LinearLayout translations=row();textArea.addView(translations);TextView translate=studioLink(translations,"日本語 → 英語",()->translateField(prompt));translate.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));TextView toggle=studioLink(translations,"タグ／文章",()->{tagMode=!tagMode;renderTags();toast(tagMode?"タグ補完オン":"文章入力モード");});toggle.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));studioDictionaryStatus=studioText(textArea,tagStatus,11,STUDIO_MUTED,false);studioDictionaryStatus.setPadding(dp(4),dp(3),dp(4),dp(4));studioDictionaryStatus.setOnClickListener(v->browseTags());
        LinearLayout promptBlockTools=row();textArea.addView(promptBlockTools);TextView dynamic=studioLink(promptBlockTools,"{ } ランダム",()->showDynamicPromptTools(prompt));dynamic.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));TextView previewPrompt=studioLink(promptBlockTools,"抽選プレビュー",()->previewDynamicPrompt());previewPrompt.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));
        extraPromptHost=column();textArea.addView(extraPromptHost);restorePromptBlocks(readDraftPromptBlocks());TextView moreBlock=studioLink(textArea,"＋ プロンプト枠を追加",()->{if(extraPromptBlocks.size()>=15){toast("追加できる枠は15個までです");return;}addPromptBlock("","");saveDraftPromptBlocks();});moreBlock.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        studioGap(textArea,6);LinearLayout quality=studioLabeledRow(textArea,"品質タグを自動追加");studioQualitySwitch=new Switch(this);quality.addView(studioQualitySwitch,new LinearLayout.LayoutParams(-2,-2));studioMutable.add(studioQualitySwitch);studioQualitySwitch.setOnCheckedChangeListener((v,on)->{if(!syncingStudio){qualityTags=on;renderTags();refreshCompactImage();}});
        studioLine(textArea);studioText(textArea,"ネガティブプロンプト",14,INK,true);studioGap(textArea,7);detach(negative);negative.setMinLines(2);negative.setMaxLines(4);negative.setBackground(round(Color.WHITE,12,0));textArea.addView(negative,new LinearLayout.LayoutParams(-1,-2));studioMutable.add(negative);
        LinearLayout negTools=row();textArea.addView(negTools);for(String name:new String[]{"＋ タグ","呼び出す","保存","英訳","{ }"}){TextView link=studioLink(negTools,name,()->{switch(name){case "＋ タグ":browseTags(negative);break;case "呼び出す":showPromptPresets(true);break;case "保存":savePromptPreset(true);break;case "英訳":translateField(negative);break;case "{ }":showDynamicPromptTools(negative);break;}});link.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));}
        LinearLayout sizes=studioSection("サイズ・枚数","ratio",()->resetStudio("size"));
        LinearLayout sr=studioLabeledRow(sizes,"画像サイズ");studioSizeValue=studioLink(sr,"",()->editStudioDimensions());studioSizeValue.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(34)));
        studioText(sizes,"縦横比",13,STUDIO_MUTED,true);studioGap(sizes,6);LinearLayout ratios=row();sizes.addView(ratios);int[][] dims={{9,16},{2,3},{1,1},{3,2},{16,9}};String[] titles={"9:16","2:3","1:1","3:2","16:9"};for(int i=0;i<dims.length;i++){AspectTile tile=new AspectTile(titles[i],dims[i][0],dims[i][1]);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(78),1);if(i>0)lp.leftMargin=dp(5);ratios.addView(tile,lp);studioRatios.add(tile);studioMutable.add(tile);}
        studioGap(sizes,13);studioText(sizes,"画質（解像度）",14,INK,true);studioGap(sizes,8);LinearLayout resolutions=null;for(int i=0;i<STUDIO_RESOLUTIONS.length;i++){if(i%4==0){if(i>0)studioGap(sizes,5);resolutions=row();sizes.addView(resolutions);}final int n=STUDIO_RESOLUTIONS[i];Button tile=button(resolutions,""+n,v->{if(imageDraftLocked())return;applyStudioSize(currentImageRatio(),n);});compactButton(tile,40);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),1);if(i%4>0)lp.leftMargin=dp(5);tile.setLayoutParams(lp);tile.setTag(n);tile.setContentDescription("解像度 "+n+"px相当");studioResolutionTiles.add(tile);studioMutable.add(tile);}studioGap(sizes,5);studioText(sizes,"数値は正方形換算。1536以上はGPU負荷・構図崩れに注意。最大辺3072px。",11,STUDIO_MUTED,false);
        studioGap(sizes,13);studioText(sizes,"生成枚数",14,INK,true);studioGap(sizes,8);LinearLayout counts=row();sizes.addView(counts);for(int n:new int[]{1,2,4,8}){Button tile=button(counts,n+"枚",v->{if(imageDraftLocked())return;imageCount=n;renderImageControls();});compactButton(tile,40);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),1);if(n!=1)lp.leftMargin=dp(5);tile.setLayoutParams(lp);tile.setTag(n);studioCounts.add(tile);studioMutable.add(tile);}
        LinearLayout settings=studioSection("生成の調整","sliders",()->resetStudio("settings"));
        studioSlider(settings,"Steps（生成ステップ数）",steps,1,100,1,"速い","細かく調整");studioLine(settings);studioSlider(settings,"CFG（指示への忠実度）",cfg,0,300,10,"自由に描く","指示を重視");studioLine(settings);
        studioText(settings,"Sampler（生成方式）",14,INK,true);studioGap(settings,8);HorizontalScrollView samplerScroll=new HorizontalScrollView(this);samplerScroll.setHorizontalScrollBarEnabled(false);LinearLayout samplers=row();samplerScroll.addView(samplers);settings.addView(samplerScroll);for(String sampler:SAMPLERS){Button chip=button(samplers,"Default".equals(sampler)?"自動":sampler,v->{if(imageDraftLocked())return;imageSampler=sampler;renderImageControls();});compactButton(chip,38);chip.setTag(sampler);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(38));lp.rightMargin=dp(5);chip.setLayoutParams(lp);studioSamplers.add(chip);studioMutable.add(chip);}
        studioLine(settings);LinearLayout seedRow=studioLabeledRow(settings,"Seedを固定");studioSeedSwitch=new Switch(this);seedRow.addView(studioSeedSwitch,new LinearLayout.LayoutParams(-2,-2));studioMutable.add(studioSeedSwitch);studioSeedValue=studioLink(settings,"ランダム",()->editStudioSeed());studioSeedValue.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);studioSeedSwitch.setOnCheckedChangeListener((v,on)->{if(syncingStudio)return;if(!on)seed.setText("-1");else{JSONObject item=readWork(selectedWork);long val=item==null?-1:item.optLong("seed",-1);seed.setText(""+(val>=0?val:new java.security.SecureRandom().nextInt(Integer.MAX_VALUE)));}refreshCompactImage();});
        LinearLayout refs=studioSection("参考にする素材","layers",()->resetStudio("refs"));
        LinearLayout tiles=row();refs.addView(tiles);studioSourceArt=new ImageView(this);studioRefArt=new ImageView(this);studioSourceGlyph=new StudioIconView("image",PURPLE);studioRefGlyph=new StudioIconView("portrait",PURPLE);
        studioSourceValue=studioMaterialTile(tiles,"元画像",studioSourceArt,studioSourceGlyph,()->chooseImageSource());studioReferenceValue=studioMaterialTile(tiles,"参照画像",studioRefArt,studioRefGlyph,()->chooseReference());
        studioStrengthArea=column();refs.addView(studioStrengthArea);TextView sourceEditor=studioLink(studioStrengthArea,"元画像を編集　›",()->openSourceEditor());sourceEditor.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);regionPromptLink=studioLink(studioStrengthArea,"部分修正のプロンプト　›",()->editRegionPrompt());regionPromptLink.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);regionPromptLink.setVisibility(View.GONE);studioGap(studioStrengthArea,12);studioSlider(studioStrengthArea,"元画像からの変化量",imageStrength,5,100,100,"元画像に近い","大きく変える");
        studioLine(refs);LinearLayout loraRow=studioLabeledRow(refs,"追加モデル（LoRA）");studioLoraValue=studioLink(loraRow,"0件 ＋",()->manageLoras());studioLoraValue.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(36)));studioGap(refs,4);TextView book=studioLink(refs,"キャラクター・絵柄の登録／適用　›",()->showCharacterBook());book.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        LinearLayout tools=row();studioBody.addView(tools);TextView source=studioLink(tools,"モデルの取得元",()->chooseModelSource(model.getText().toString()));source.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));TextView logs=studioLink(tools,"実行ログ",()->showLogs());logs.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));TextView works=studioLink(tools,"作品一覧",()->showPage("works"));works.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));
        imageFooter.removeAllViews();imageFooter.setPadding(dp(12),dp(6),dp(12),dp(6));imageFooter.setBackgroundColor(BG);compactContext=caption(imageFooter,"");compactContext.setVisibility(View.GONE);imageFooter.addView(imageFooterStatus,new LinearLayout.LayoutParams(-1,-2));imageFooterStatus.setVisibility(View.GONE);imageFooterStatus.setMaxLines(2);loadProgressDetail=caption(imageFooter,"");loadProgressDetail.setMaxLines(2);loadProgressDetail.setVisibility(View.GONE);loadProgressBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);loadProgressBar.setMax(1000);loadProgressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(PURPLE));loadProgressBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PURPLE));imageFooter.addView(loadProgressBar,new LinearLayout.LayoutParams(-1,dp(5)));loadProgressBar.setVisibility(View.GONE);
        LinearLayout blindRow=studioLabeledRow(imageFooter,"ブラインド生成");blindSwitch=new Switch(this);blindSwitch.setContentDescription("生成画像を見ないでZIP共有する");blindSwitch.setChecked(blindMode);blindRow.addView(blindSwitch,new LinearLayout.LayoutParams(-2,-2));blindSwitch.setOnCheckedChangeListener((v,on)->{if(syncingStudio)return;blindMode=on;getPreferences(0).edit().putBoolean("blindMode.v1",on).apply();picture.setText(on?"ブラインド生成":"生成する");});picture.setText(blindMode?"ブラインド生成":"生成する");
        LinearLayout bottom=row();bottom.setGravity(Gravity.CENTER_VERTICAL);imageFooter.addView(bottom);
        compactOptions=button(bottom,"リセット",v->showStudioReset());compactButton(compactOptions,48);setStudioButtonIcon(compactOptions,"reset");LinearLayout.LayoutParams op=new LinearLayout.LayoutParams(dp(106),dp(48));op.rightMargin=dp(8);compactOptions.setLayoutParams(op);
        detach(picture);bottom.addView(picture,new LinearLayout.LayoutParams(0,dp(48),1));picture.setTextSize(15);detach(imageStop);bottom.addView(imageStop,new LinearLayout.LayoutParams(0,dp(48),1));imageStop.setText("中断する");imageStop.setVisibility(View.GONE);
        compactActions.setVisibility(View.GONE);imageWorkspace.setVisibility(View.GONE);
    }
    private TextView studioMaterialTile(LinearLayout row,String label,ImageView art,StudioIconView glyph,Runnable action){
        LinearLayout tile=column();tile.setGravity(Gravity.CENTER);tile.setPadding(dp(7),dp(7),dp(7),dp(8));tile.setBackground(round(Color.WHITE,13,0));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.rightMargin=dp(5);row.addView(tile,lp);
        FrameLayout preview=new FrameLayout(this);preview.setBackground(round(STUDIO_ACCENT,10,0));preview.setClipToOutline(true);tile.addView(preview,new LinearLayout.LayoutParams(-1,dp(83)));art.setScaleType(ImageView.ScaleType.CENTER_CROP);preview.addView(art,new FrameLayout.LayoutParams(-1,-1));preview.addView(glyph,new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER));
        studioGap(tile,6);TextView heading=studioText(tile,label,13,INK,true);heading.setGravity(Gravity.CENTER);studioGap(tile,3);TextView value=studioText(tile,"＋ 追加",11,PURPLE,false);value.setGravity(Gravity.CENTER);tile.setOnClickListener(v->{if(!workspaceLocked())action.run();});tile.setContentDescription(label);studioMutable.add(tile);return value;
    }
    private void studioSlider(LinearLayout parent,String name,EditText target,int min,int max,int scale,String low,String high){studioSliders.add(new StudioSlider(parent,name,target,min,max,scale,low,high));}
    private class StudioSlider{
        final EditText target;final SeekBar seek;final TextView value;final int min,max,scale;
        StudioSlider(LinearLayout parent,String name,EditText target,int min,int max,int scale,String low,String high){
            this.target=target;this.min=min;this.max=max;this.scale=scale;LinearLayout r=studioLabeledRow(parent,name);value=studioLink(r,"",()->editStudioNumber(name,this));value.setBackground(round(Color.WHITE,9,0));value.setLayoutParams(new LinearLayout.LayoutParams(dp(75),dp(34)));
            seek=new SeekBar(MainActivity.this);seek.setMax(max-min);seek.setPadding(dp(5),0,dp(5),0);seek.setProgressTintList(android.content.res.ColorStateList.valueOf(PURPLE));seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xffded8e8));seek.setThumbTintList(android.content.res.ColorStateList.valueOf(PURPLE));parent.addView(seek,new LinearLayout.LayoutParams(-1,dp(40)));studioMutable.add(seek);
            LinearLayout hints=row();parent.addView(hints);TextView a=studioText(hints,low,11,STUDIO_MUTED,false);a.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));TextView b=studioText(hints,high,11,STUDIO_MUTED,false);b.setGravity(Gravity.END);b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){rememberDraft();}public void onProgressChanged(SeekBar s,int n,boolean user){if(!user||syncingStudio||imageDraftLocked())return;int v=n+min;target.setText(format(v));show(v);}});
        }
        String format(int v){return scale==1?""+v:scale==10?String.format(Locale.US,"%.1f",v/10.0):String.format(Locale.US,"%.2f",v/100.0);}
        void show(int v){value.setText(scale==100?v+"%":format(v));}
        void sync(){try{int v=(int)Math.round(Double.parseDouble(target.getText().toString())*scale);v=Math.max(min,Math.min(max,v));seek.setProgress(v-min);show(v);}catch(Exception e){value.setText("—");}}
    }
    private void editStudioNumber(String name,StudioSlider s){LinearLayout body=column();body.setPadding(dp(18),dp(4),dp(18),dp(8));EditText input=field(body,name,s.scale==100?s.value.getText().toString().replace("%",""):s.target.getText().toString());input.setInputType(InputType.TYPE_CLASS_NUMBER|(s.scale==10?InputType.TYPE_NUMBER_FLAG_DECIMAL:0));AlertDialog d=new StudioDialogBuilder(this).setTitle(name+(s.scale==100?"（%）":"")).setView(body).setPositiveButton("適用",null).setNegativeButton("取消",null).create();d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{double n=Double.parseDouble(input.getText().toString());int raw=(int)Math.round(n*(s.scale==100?1:s.scale));if(!Double.isFinite(n)||raw<s.min||raw>s.max)throw new IOException();s.target.setText(s.format(raw));refreshCompactImage();rememberDraft();d.dismiss();}catch(Exception e){input.setError("範囲内の数値を入力してください");}});}
    private void editStudioDimensions(){if("mask".equals(imageEditMode)){toast("部分修正では元画像のサイズを維持します");return;}LinearLayout body=column();body.setPadding(dp(18),0,dp(18),dp(8));EditText w=field(body,"幅（px）",width.getText().toString()),h=field(body,"高さ（px）",height.getText().toString());w.setInputType(InputType.TYPE_CLASS_NUMBER);h.setInputType(InputType.TYPE_CLASS_NUMBER);caption(body,"256〜3072px、8の倍数");AlertDialog d=new StudioDialogBuilder(this).setTitle("画像サイズ").setView(body).setPositiveButton("適用",null).setNegativeButton("取消",null).create();d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{int x=Integer.parseInt(w.getText().toString()),y=Integer.parseInt(h.getText().toString());if(x<256||y<256||x>IMAGE_MAX_EDGE||y>IMAGE_MAX_EDGE||x%8!=0||y%8!=0)throw new IOException();width.setText(""+x);height.setText(""+y);renderImageControls();rememberDraft();d.dismiss();}catch(Exception e){toast("256〜3072px、8の倍数で指定してください");}});}
    private void editStudioSeed(){LinearLayout body=column();body.setPadding(dp(18),0,dp(18),dp(8));EditText input=field(body,"シード値",seed.getText().toString().equals("-1")?"":seed.getText().toString());input.setInputType(InputType.TYPE_CLASS_NUMBER);AlertDialog d=new StudioDialogBuilder(this).setTitle("シード値").setView(body).setPositiveButton("固定",null).setNeutralButton("ランダム",(a,b)->{seed.setText("-1");refreshCompactImage();}).setNegativeButton("取消",null).create();d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{long n=Long.parseLong(input.getText().toString());if(n<0)throw new IOException();seed.setText(""+n);refreshCompactImage();rememberDraft();d.dismiss();}catch(Exception e){input.setError("0以上の整数を入力してください");}});}
    private void showStudioTagEdit(){ArrayList<String> tags=currentTags();if(tags.isEmpty()){toast("タグがありません");return;}new StudioDialogBuilder(this).setTitle("タグを編集").setItems(tags.toArray(new String[0]),(d,i)->editTag(i)).setNegativeButton("閉じる",null).show();}
    private void showStudioReset(){new StudioDialogBuilder(this).setTitle("リセット").setItems(new String[]{"描きたい内容・描きたくない要素","サイズ・枚数","生成の調整","元画像・参照画像・追加モデル","すべての制作設定"},(d,i)->resetStudio(new String[]{"prompt","size","settings","refs","all"}[i])).setNegativeButton("取消",null).show();}
    private void resetStudio(String kind){
        if(imageDraftLocked())return;if("size".equals(kind)&&"mask".equals(imageEditMode)){toast("部分修正では元画像のサイズを維持します");return;}String label="all".equals(kind)?"すべての制作設定":"prompt".equals(kind)?"入力内容":"size".equals(kind)?"サイズ・枚数":"settings".equals(kind)?"生成の調整":"参考素材";
        new StudioDialogBuilder(this).setTitle(label+"をリセットしますか？").setMessage("生成済みの作品、保存タグ、モデルは削除しません。").setNegativeButton("取消",null).setPositiveButton("リセット",(d,i)->{
            boolean all="all".equals(kind);if(all||"prompt".equals(kind)){prompt.setText("");for(PromptBlock block:extraPromptBlocks)block.input.setText("");negative.setText("");qualityTags=false;saveDraftPromptBlocks();}
            if(all||"refs".equals(kind)){imageSourcePath="";imageMaskPath="";imageEditMode="normal";imageRegionPrompt="";regionUseBase=false;imageRefPath="";imageRefType="style";imageRefScale=.55;imageLoras=new JSONArray();parentWork="";imageStrength.setText("0.45");}
            if(all||"size".equals(kind)||"settings".equals(kind)){String oldW=width.getText().toString(),oldH=height.getText().toString(),oldSteps=steps.getText().toString(),oldCfg=cfg.getText().toString(),oldSeed=seed.getText().toString(),oldNeg=negative.getText().toString(),oldSampler=imageSampler,oldStrength=imageStrength.getText().toString();int oldCount=imageCount;boolean oldQuality=qualityTags;JSONArray oldLoras=imageLoras;JSONObject oldComponents=imageComponents;defaultImageSettings(model.getText().toString());negative.setText(oldNeg);qualityTags=oldQuality;imageLoras=oldLoras;if(!all)imageComponents=oldComponents;imageStrength.setText(oldStrength);if(!all&&"size".equals(kind)){steps.setText(oldSteps);cfg.setText(oldCfg);seed.setText(oldSeed);imageSampler=oldSampler;}if(!all&&"settings".equals(kind)){width.setText(oldW);height.setText(oldH);imageCount=oldCount;}}
            renderTags();renderImageControls();rememberDraft();toast("リセットしました");
        }).show();
    }
    private String resolutionDimensions(){return width.getText()+"x"+height.getText();}
    private int currentResolution(){if(selectedResolutionPreset>0&&selectedResolutionDimensions.equals(resolutionDimensions()))return selectedResolutionPreset;try{double area=Math.sqrt((double)Integer.parseInt(width.getText().toString())*Integer.parseInt(height.getText().toString())),ratio=currentImageRatio();int nearest=1024;double best=Double.MAX_VALUE;for(int n:STUDIO_RESOLUTIONS){double effective=Math.min(n,IMAGE_MAX_EDGE/Math.sqrt(Math.max(ratio,1/ratio)));double delta=Math.abs(Math.log(area/effective));if(delta<best){best=delta;nearest=n;}}return nearest;}catch(Exception e){return 1024;}}
    private AspectTile currentAspect(){if(studioRatios.isEmpty())return null;double ratio=1;try{ratio=Double.parseDouble(width.getText().toString())/Double.parseDouble(height.getText().toString());}catch(Exception ignored){}AspectTile result=studioRatios.get(0);double best=Double.MAX_VALUE;for(AspectTile t:studioRatios){double delta=Math.abs(Math.log(ratio/(t.w/(double)t.h)));if(delta<best){result=t;best=delta;}}return result;}
    private double currentImageRatio(){try{double r=Double.parseDouble(width.getText().toString())/Double.parseDouble(height.getText().toString());AspectTile t=currentAspect();if(t!=null&&Math.abs(Math.log(r/(t.w/(double)t.h)))<.025)return t.w/(double)t.h;return Double.isFinite(r)&&r>0?r:1;}catch(Exception e){return 1;}}
    private void applyStudioSize(AspectTile t,int quality){if(t!=null)applyStudioSize(t.w/(double)t.h,quality);}
    private void applyStudioSize(double ratio,int quality){
        if(imageDraftLocked())return;if("mask".equals(imageEditMode)){toast("部分修正では元画像のサイズを維持します");return;}
        double x=quality*Math.sqrt(ratio),y=quality/Math.sqrt(ratio),scale=Math.min(1,IMAGE_MAX_EDGE/Math.max(x,y));int w=Math.max(256,(int)Math.round(x*scale/16)*16),h=Math.max(256,(int)Math.round(y*scale/16)*16);width.setText(""+w);height.setText(""+h);selectedResolutionPreset=quality;selectedResolutionDimensions=resolutionDimensions();renderImageControls();rememberDraft();
    }
    private class AspectTile extends View{
        final String name;final int w,h;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);boolean chosen;
        AspectTile(String name,int w,int h){super(MainActivity.this);this.name=name;this.w=w;this.h=h;setContentDescription(name+" "+w+"×"+h);setOnClickListener(v->{if(imageDraftLocked())return;applyStudioSize(this,currentResolution());});}
        void select(boolean value){chosen=value;setSelected(value);invalidate();}
        @Override protected void onDraw(Canvas c){super.onDraw(c);float ww=getWidth(),hh=getHeight();p.setStyle(Paint.Style.FILL);p.setColor(chosen?STUDIO_ACCENT:Color.WHITE);c.drawRoundRect(0,0,ww,hh,dp(11),dp(11),p);float max=dp(33),rw=max*w/Math.max(w,h),rh=max*h/Math.max(w,h),cx=ww/2,cy=dp(25);p.setColor(chosen?PURPLE:0xffa7a0b1);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1.8f));c.drawRoundRect(cx-rw/2,cy-rh/2,cx+rw/2,cy+rh/2,dp(3),dp(3),p);p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));p.setTextSize(dp(11));p.setColor(chosen?PURPLE:INK);c.drawText(name,cx,hh-dp(9),p);if(chosen){p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1));c.drawRoundRect(dp(.5f),dp(.5f),ww-dp(.5f),hh-dp(.5f),dp(11),dp(11),p);p.setStyle(Paint.Style.FILL);}}
    }
    private void paintStudioIcon(Canvas c,String kind,int color,RectF bounds){
        c.save();c.translate(bounds.left,bounds.top);c.scale(bounds.width()/24,bounds.height()/24);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.65f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);Path path=new Path();
        switch(kind){
            case "image":case "ratio":c.drawRoundRect(3,4,21,20,2,2,p);if("image".equals(kind)){c.drawCircle(8,9,1.6f,p);path.moveTo(4,17);path.lineTo(10,11);path.lineTo(14,15);path.lineTo(17,12);path.lineTo(21,16);c.drawPath(path,p);}else c.drawRoundRect(8,7,16,17,1,1,p);break;
            case "portrait":c.drawCircle(12,8,4,p);path.moveTo(4,21);path.cubicTo(4,12,20,12,20,21);c.drawPath(path,p);break;
            case "text":c.drawLine(4,6,20,6,p);c.drawLine(4,11,17,11,p);c.drawLine(4,16,14,16,p);break;
            case "sliders":for(int i=0;i<3;i++){float y=5+i*7,x=i==1?15:8;c.drawLine(3,y,x-2,y,p);c.drawLine(x+2,y,21,y,p);c.drawCircle(x,y,2,p);}break;
            case "layers":path.moveTo(12,3);path.lineTo(22,9);path.lineTo(12,15);path.lineTo(2,9);path.close();path.moveTo(2,13);path.lineTo(12,19);path.lineTo(22,13);path.moveTo(2,17);path.lineTo(12,23);path.lineTo(22,17);c.drawPath(path,p);break;
            case "edit":path.moveTo(4,20);path.lineTo(5,15);path.lineTo(17,3);path.lineTo(21,7);path.lineTo(9,19);path.close();path.moveTo(14,6);path.lineTo(18,10);c.drawPath(path,p);break;
            case "copy":c.drawRoundRect(8,7,21,21,2,2,p);path.moveTo(15,3);path.lineTo(3,3);path.lineTo(3,16);c.drawPath(path,p);break;
            case "shuffle":path.moveTo(3,6);path.lineTo(7,6);path.lineTo(17,18);path.lineTo(21,18);path.moveTo(17,14);path.lineTo(21,18);path.lineTo(17,22);path.moveTo(3,18);path.lineTo(7,18);path.lineTo(17,6);path.lineTo(21,6);path.moveTo(17,2);path.lineTo(21,6);path.lineTo(17,10);c.drawPath(path,p);break;
            case "home":path.moveTo(3,11);path.lineTo(12,3);path.lineTo(21,11);path.moveTo(6,10);path.lineTo(6,21);path.lineTo(18,21);path.lineTo(18,10);path.moveTo(10,21);path.lineTo(10,15);path.lineTo(14,15);path.lineTo(14,21);c.drawPath(path,p);break;
            case "gpu":c.drawRoundRect(5,5,19,19,3,3,p);c.drawRoundRect(9,9,15,15,1,1,p);for(int i=8;i<=16;i+=4){c.drawLine(i,2,i,5,p);c.drawLine(i,19,i,22,p);c.drawLine(2,i,5,i,p);c.drawLine(19,i,22,i,p);}break;
            case "spark":path.moveTo(12,2);path.quadTo(13,10,21,12);path.quadTo(13,14,12,22);path.quadTo(10,14,3,12);path.quadTo(10,10,12,2);c.drawPath(path,p);break;
            case "search":c.drawCircle(10,10,6,p);c.drawLine(14.5f,14.5f,21,21,p);break;
            case "video":case "play":c.drawRoundRect(3,5,21,19,3,3,p);path.moveTo(10,9);path.lineTo(15,12);path.lineTo(10,15);path.close();c.drawPath(path,p);break;
            case "download":c.drawLine(12,3,12,15,p);path.moveTo(7,11);path.lineTo(12,16);path.lineTo(17,11);path.moveTo(4,18);path.lineTo(4,21);path.lineTo(20,21);path.lineTo(20,18);c.drawPath(path,p);break;
            case "lock":c.drawRoundRect(4,10,20,22,3,3,p);c.drawArc(7,2,17,16,180,180,false,p);c.drawLine(7,8,7,10,p);c.drawLine(17,8,17,10,p);c.drawLine(12,15,12,18,p);break;
            case "check":path.moveTo(4,12);path.lineTo(9,17);path.lineTo(20,6);c.drawPath(path,p);break;
            case "plus":c.drawLine(12,4,12,20,p);c.drawLine(4,12,20,12,p);break;
            case "wallet":c.drawRoundRect(3,6,21,19,3,3,p);c.drawRoundRect(15,10,22,15,2,2,p);c.drawLine(6,6,16,3,p);break;
            case "external":path.moveTo(13,4);path.lineTo(21,4);path.lineTo(21,12);path.moveTo(21,4);path.lineTo(10,15);path.moveTo(18,14);path.lineTo(18,21);path.lineTo(3,21);path.lineTo(3,6);path.lineTo(10,6);c.drawPath(path,p);break;
            case "clock":c.drawCircle(12,12,9,p);c.drawLine(12,12,12,6,p);c.drawLine(12,12,17,15,p);break;
            case "reset":c.drawArc(4,4,21,21,-130,300,false,p);path.moveTo(3,3);path.lineTo(3,10);path.lineTo(10,10);c.drawPath(path,p);break;
        }c.restore();
    }
    private class StudioIconView extends View{final String kind;final int color;StudioIconView(String k,int color){super(MainActivity.this);kind=k;this.color=color;}@Override protected void onDraw(Canvas c){paintStudioIcon(c,kind,color,new RectF(getPaddingLeft(),getPaddingTop(),getWidth()-getPaddingRight(),getHeight()-getPaddingBottom()));}}
    private void setStudioButtonIcon(Button b,String icon){setButtonGlyph(b,icon,false);if(tintFor(b)==PURPLE&&b.getHeight()<=dp(40))b.setPadding(dp(7),b.getPaddingTop(),dp(7),b.getPaddingBottom());}
    private void setButtonGlyph(Button b,String icon,boolean top){android.graphics.drawable.Drawable drawable=new android.graphics.drawable.Drawable(){@Override public void draw(Canvas c){paintStudioIcon(c,icon,b.getCurrentTextColor(),new RectF(getBounds()));}@Override public void setAlpha(int a){}@Override public void setColorFilter(ColorFilter f){}@Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}};int size=dp(top?22:17);drawable.setBounds(0,0,size,size);if(top)b.setCompoundDrawables(null,drawable,null,null);else{b.setCompoundDrawables(drawable,null,null,null);b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);b.setPadding(dp(14),b.getPaddingTop(),dp(12),b.getPaddingBottom());}b.setCompoundDrawablePadding(dp(top?4:6));}
    private void styleStudioChip(Button b,boolean selected){int color=selected?PURPLE:STUDIO_MUTED;if(b.getCurrentTextColor()==color&&b.getBackground() instanceof android.graphics.drawable.GradientDrawable)return;b.setTextColor(color);b.setBackground(round(selected?STUDIO_ACCENT:Color.WHITE,10,selected?PURPLE:0));}
    private void refreshCompactImage(){
        if(compactPrompt==null||studioSeedSwitch==null||syncingStudio)return;syncingStudio=true;
        try{
            compactModel.setText(shortModel(model.getText().toString())+"　⌄");studioSizeValue.setText(width.getText()+" × "+height.getText()+"  ›");
            AspectTile aspect=currentAspect();for(AspectTile tile:studioRatios)tile.select(tile==aspect&&Math.abs(Math.log(currentImageRatio()/(tile.w/(double)tile.h)))<.025);int resolution=currentResolution();for(Button tile:studioResolutionTiles)styleStudioChip(tile,((Integer)tile.getTag())==resolution);
            for(Button tile:studioCounts)styleStudioChip(tile,((Integer)tile.getTag())==imageCount);for(Button tile:studioSamplers)styleStudioChip(tile,imageSampler.equals(tile.getTag()));
            for(StudioSlider slider:studioSliders)slider.sync();studioSeedSwitch.setChecked(!"-1".contentEquals(seed.getText()));studioSeedValue.setText("-1".contentEquals(seed.getText())?"ランダム　›":seed.getText()+"　›");studioQualitySwitch.setChecked(qualityTags);
            boolean source=validInput(imageSourcePath),ref=validInput(imageRefPath);studioStrengthArea.setVisibility(source?View.VISIBLE:View.GONE);if(regionPromptLink!=null){boolean mask=source&&"mask".equals(imageEditMode);regionPromptLink.setVisibility(mask?View.VISIBLE:View.GONE);String rp=imageRegionPrompt.trim();regionPromptLink.setText(rp.isEmpty()?"部分修正のプロンプトを入力　›":"部分修正： "+(rp.length()>35?rp.substring(0,35)+"…":rp)+"　›");}
            if(!shownSourcePath.equals(source?imageSourcePath:"")){shownSourcePath=source?imageSourcePath:"";studioSourceArt.setImageBitmap(source?decodeSmall(new File(getFilesDir(),imageSourcePath),180):null);}studioSourceGlyph.setVisibility(source?View.GONE:View.VISIBLE);studioSourceValue.setText(source?("mask".equals(imageEditMode)?"部分修正":"設定済み · 変更"):"＋ 追加");
            if(!shownReferencePath.equals(ref?imageRefPath:"")){shownReferencePath=ref?imageRefPath:"";studioRefArt.setImageBitmap(ref?decodeSmall(new File(getFilesDir(),imageRefPath),180):null);}studioRefGlyph.setVisibility(ref?View.GONE:View.VISIBLE);studioReferenceValue.setText(ref?("face".equals(imageRefType)?"人物":"絵柄")+" · "+Math.round(imageRefScale*100)+"%":"＋ 追加");studioLoraValue.setText(imageLoras.length()+"件  ＋");refreshComponentSummary();
            compactActions.setVisibility(hasImage&&!blindCanvas?View.VISIBLE:View.GONE);compactEdit.setVisibility(hasImage&&!blindCanvas?View.VISIBLE:View.GONE);imageEmpty.setVisibility(hasImage&&!blindCanvas?View.GONE:View.VISIBLE);refreshBlindControls();
            int target=dp(170);if(hasImage&&image.getDrawable()!=null){int w=image.getDrawable().getIntrinsicWidth(),h=image.getDrawable().getIntrinsicHeight();if(w>0&&h>0)target=Math.max(dp(180),Math.min(dp(420),(int)((getResources().getDisplayMetrics().widthPixels-dp(24))*h/(float)w)));}ViewGroup.LayoutParams lp=imageCanvas.getLayoutParams();if(lp.height!=target){lp.height=target;imageCanvas.setLayoutParams(lp);}
        }finally{syncingStudio=false;}
    }
    private class StudioDialogBuilder extends AlertDialog.Builder{
        StudioDialogBuilder(Context context){super(context,R.style.StudioDialogTheme);}
        @Override public AlertDialog create(){AlertDialog dialog=super.create();Window w=dialog.getWindow();if(w!=null){w.setBackgroundDrawable(round(0xfffcfbff,24,0));w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);WindowManager.LayoutParams lp=w.getAttributes();lp.dimAmount=.42f;w.setAttributes(lp);}dialog.setOnShowListener(v->{for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){Button button=dialog.getButton(which);if(button!=null){button.setAllCaps(false);button.setTextColor(which==AlertDialog.BUTTON_POSITIVE?pageColor(currentPage):STUDIO_MUTED);button.setTypeface(null,Typeface.BOLD);}}});return dialog;}
        @Override public AlertDialog show(){AlertDialog d=create();d.show();return d;}
    }
    private class PromptBlock {
        LinearLayout root; EditText input; TextView title; String name;
        final ArrayList<View> controls=new ArrayList<>();
    }
    private JSONArray readDraftPromptBlocks(){try{return new JSONArray(getPreferences(0).getString("promptBlocks.v1","[]"));}catch(Exception e){return new JSONArray();}}
    private JSONArray promptBlocksSnapshot(){
        JSONArray result=new JSONArray();for(PromptBlock block:extraPromptBlocks)try{result.put(obj("name",block.name,"text",block.input.getText().toString()));}catch(JSONException ignored){}return result;
    }
    private void saveDraftPromptBlocks(){if(!restoringPromptBlocks&&extraPromptHost!=null)getPreferences(0).edit().putString("promptBlocks.v1",promptBlocksSnapshot().toString()).apply();}
    private void restorePromptBlocks(JSONArray items){
        if(extraPromptHost==null)return;restoringPromptBlocks=true;
        try{for(PromptBlock block:extraPromptBlocks)studioMutable.removeAll(block.controls);extraPromptBlocks.clear();extraPromptHost.removeAllViews();
            if(items!=null)for(int i=0;i<Math.min(items.length(),15);i++){JSONObject item=items.optJSONObject(i);if(item!=null)addPromptBlock(item.optString("name"),item.optString("text"));}}
        finally{restoringPromptBlocks=false;}saveDraftPromptBlocks();
    }
    private TextView blockLink(PromptBlock block,LinearLayout row,String label,Runnable action){TextView link=studioLink(row,label,action);block.controls.add(link);return link;}
    private void refreshPromptBlockTitles(){for(int i=0;i<extraPromptBlocks.size();i++){PromptBlock block=extraPromptBlocks.get(i);block.title.setText(block.name.isEmpty()?"プロンプト "+(i+2):block.name);}}
    private void addPromptBlock(String name,String initial){
        PromptBlock block=new PromptBlock();block.name=name;block.root=column();extraPromptHost.addView(block.root);studioGap(block.root,6);
        LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);block.root.addView(header);
        block.title=blockLink(block,header,"",()->{EditText rename=new EditText(this);rename.setSingleLine(true);rename.setHint("例：人物・衣装・背景");rename.setText(block.name);new StudioDialogBuilder(this).setTitle("枠の名前").setView(rename).setNegativeButton("取消",null).setPositiveButton("保存",(d,i)->{block.name=rename.getText().toString().trim();refreshPromptBlockTitles();saveDraftPromptBlocks();}).show();});block.title.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);block.title.setLayoutParams(new LinearLayout.LayoutParams(0,dp(36),1));
        blockLink(block,header,"クリア",()->{block.input.setText("");saveDraftPromptBlocks();});
        blockLink(block,header,"削除",()->{Runnable remove=()->{extraPromptBlocks.remove(block);studioMutable.removeAll(block.controls);extraPromptHost.removeView(block.root);refreshPromptBlockTitles();saveDraftPromptBlocks();};if(block.input.length()==0)remove.run();else new StudioDialogBuilder(this).setTitle("このプロンプト枠を削除しますか？").setNegativeButton("取消",null).setPositiveButton("削除",(d,i)->remove.run()).show();});
        block.input=field(block.root,"プロンプトを入力",initial);block.input.setMinLines(2);block.input.setMaxLines(6);block.input.setBackground(round(Color.WHITE,12,LINE));studioMutable.add(block.input);block.controls.add(block.input);
        LinearLayout actions=row();block.root.addView(actions);TextView tags=blockLink(block,actions,"＋ タグ",()->browseTags(block.input));tags.setLayoutParams(new LinearLayout.LayoutParams(0,dp(34),1));TextView dice=blockLink(block,actions,"{ } ランダム",()->showDynamicPromptTools(block.input));dice.setLayoutParams(new LinearLayout.LayoutParams(0,dp(34),1));TextView presets=blockLink(block,actions,"プリセット",()->new StudioDialogBuilder(this).setTitle("プロンプトプリセット").setItems(new String[]{"呼び出す","保存","英訳"},(d,i)->{if(i==0)showPromptPresets(block.input,false);else if(i==1)savePromptPreset(block.input,false);else translateField(block.input);}).setNegativeButton("取消",null).show());presets.setLayoutParams(new LinearLayout.LayoutParams(0,dp(34),1));
        block.input.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){}public void afterTextChanged(android.text.Editable e){saveDraftPromptBlocks();}});
        extraPromptBlocks.add(block);refreshPromptBlockTitles();
    }
    private String combinedPositivePrompt(){
        String value=prompt.getText().toString().trim();for(PromptBlock block:extraPromptBlocks){String next=block.input.getText().toString().trim();if(!next.isEmpty())value=value.isEmpty()?next:tagMode?combineTags(value,next):value+"\n"+next;}return value;
    }
    private String effectiveImagePrompt(String value,String region,boolean mask,boolean useBase,boolean quality){
        if(mask)value=useBase?combineTags(value,region):region;if(quality&&!value.trim().isEmpty())value=combineTags("masterpiece, best quality",value);return value;
    }
    // Only braces containing top-level pipes are random choices. Escaped delimiters are literal.
    private static boolean dynamicEscape(char c){return c=='{'||c=='}'||c=='|'||c=='\\';}
    private static int dynamicGroupEnd(String value,int start){
        int depth=0;for(int i=start;i<value.length();i++){char c=value.charAt(i);if(c=='\\'&&i+1<value.length()&&dynamicEscape(value.charAt(i+1))){i++;continue;}if(c=='{')depth++;else if(c=='}'&&--depth==0)return i;}return -1;
    }
    private static String expandDynamicPrompt(String value,Random random,int depth){
        if(depth>32)throw new IllegalArgumentException("ランダム構文の入れ子が深すぎます");
        StringBuilder out=new StringBuilder();
        for(int i=0;i<value.length();i++){char c=value.charAt(i);
            if(c=='\\'&&i+1<value.length()&&dynamicEscape(value.charAt(i+1))){out.append(value.charAt(++i));continue;}
            if(c!='{'){out.append(c);continue;}
            int end=dynamicGroupEnd(value,i);if(end<0)throw new IllegalArgumentException("ランダム構文の } がありません");
            String group=value.substring(i+1,end);ArrayList<String> choices=new ArrayList<>();int start=0,nesting=0;
            for(int j=0;j<group.length();j++){char g=group.charAt(j);if(g=='\\'&&j+1<group.length()&&dynamicEscape(group.charAt(j+1))){j++;continue;}if(g=='{')nesting++;else if(g=='}')nesting--;else if(g=='|'&&nesting==0){choices.add(group.substring(start,j));start=j+1;}}
            if(choices.isEmpty())out.append('{').append(expandDynamicPrompt(group,random,depth+1)).append('}');
            else{choices.add(group.substring(start));out.append(expandDynamicPrompt(choices.get(random.nextInt(choices.size())).trim(),random,depth+1));}
            i=end;
        }return out.toString();
    }
    private static Random promptRandom(long seed){long z=seed+0x9e3779b97f4a7c15L;z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return new Random(z^(z>>>31));}
    private void showDynamicPromptTools(EditText target){
        if(imageDraftLocked())return;LinearLayout body=column();body.setPadding(dp(16),0,dp(16),dp(8));studioText(body,"候補を | で区切ると、画像ごとに1つ選びます。",13,STUDIO_MUTED,false);
        EditText options=field(body,"例：red hair|blue hair|silver hair","");options.setMinLines(2);studioText(body,"入れ子も可：{day|{sunset|night}}",12,STUDIO_MUTED,false);
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle("ランダム抽選").setView(body).setNegativeButton("閉じる",null).setPositiveButton("挿入",null).create();dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String text=options.getText().toString().trim();if(text.isEmpty()||!text.contains("|")){options.setError("候補を | で区切ってください");return;}String group="{"+text+"}";try{expandDynamicPrompt(group,new Random(),0);}catch(IllegalArgumentException e){options.setError(e.getMessage());return;}if(imageDraftLocked())return;String old=target.getText().toString();int start=target.getSelectionStart(),end=target.getSelectionEnd();if(start<0||end<0)start=end=old.length();int a=Math.min(start,end),b=Math.max(start,end);String prefix=old.substring(0,a),suffix=old.substring(b);String separator=a==b&&a==old.length()&&!prefix.trim().isEmpty()&&!Character.isWhitespace(prefix.charAt(prefix.length()-1))?(tagMode?(prefix.endsWith(",")?" ":", "):" "):"";target.setText(prefix+separator+group+suffix);target.setSelection(a+separator.length()+group.length());rememberDraft();dialog.dismiss();});
    }
    private void previewDynamicPrompt(){
        if(imageDraftLocked())return;try{String raw=effectiveImagePrompt(combinedPositivePrompt(),imageRegionPrompt,"mask".equals(imageEditMode),regionUseBase,qualityTags);long fixed=Long.parseLong(seed.getText().toString());Random random=promptRandom(fixed<0?new java.security.SecureRandom().nextLong():fixed);String pos=expandDynamicPrompt(raw,random,0),neg=expandDynamicPrompt(negative.getText().toString(),random,0);new StudioDialogBuilder(this).setTitle("抽選プレビュー").setMessage(pos+(neg.isEmpty()?"":"\n\nNegative:\n"+neg)+(fixed<0?"\n\n生成時は再抽選します。":"\n\n固定Seedの1枚目と同じ抽選です。")).setPositiveButton("閉じる",null).show();}catch(Exception e){toast(e.getMessage()==null?"抽選構文を確認してください":e.getMessage());}
    }
    private void openPromptEditor(){
        if(workspaceLocked()||promptEditorOpen)return;promptEditorOpen=true;
        LinearLayout content=column();content.setPadding(dp(16),dp(4),dp(16),dp(8));ScrollView sc=new ScrollView(this);sc.setFillViewport(false);sc.addView(content);
        View[] moved={prompt,tagSuggestionScroll,tagChips,negative};ViewGroup[] parents=new ViewGroup[moved.length];int[] indexes=new int[moved.length];ViewGroup.LayoutParams[] params=new ViewGroup.LayoutParams[moved.length];
        // Record indices before moving any views.
        for(int i=0;i<moved.length;i++){parents[i]=(ViewGroup)moved[i].getParent();indexes[i]=parents[i].indexOfChild(moved[i]);params[i]=moved[i].getLayoutParams();}
        for(View v:moved)detach(v);
        LinearLayout header=row();content.addView(header);TextView h=title(header,"描きたい内容",15);h.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));Button mode=button(header,tagMode?"タグ":"文章",v->{tagMode=!tagMode;renderTags();modeLabel((Button)v);});compactButton(mode,40);mode.setLayoutParams(new LinearLayout.LayoutParams(dp(76),dp(40)));
        content.addView(prompt,new LinearLayout.LayoutParams(-1,-2));prompt.setVisibility(View.VISIBLE);prompt.setMinLines(4);prompt.setMaxLines(9);
        content.addView(tagSuggestionScroll,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout toolbar=row();content.addView(toolbar);
        Button find=button(toolbar,"タグを探す",v->browseTags());compactButton(find,40);find.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));
        Button saved=button(toolbar,"よく使うタグ",v->showPromptParts());compactButton(saved,40);saved.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));
        Button more=button(toolbar,"その他",v->new StudioDialogBuilder(this).setTitle("入力の補助").setItems(new String[]{"タグを個別に編集","現在のタグを保存","品質タグ "+(qualityTags?"をオフ":"をオン"),"キャラクター・絵柄の登録"},(d,i)->{if(i==0){tagChips.setVisibility(View.VISIBLE);}if(i==1)savePromptPart();if(i==2){qualityTags=!qualityTags;renderTags();}if(i==3)showCharacterBook();}).show());compactButton(more,40);more.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),0.8f));
        content.addView(tagChips,new LinearLayout.LayoutParams(-1,-2));renderTags();tagChips.setVisibility(View.GONE);
        title(content,"描きたくない要素",14);content.addView(negative,new LinearLayout.LayoutParams(-1,-2));negative.setMaxLines(4);
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle("プロンプト").setView(sc).setPositiveButton("完了",null).create();
        dialog.setOnDismissListener(d->{for(View v:moved)detach(v);Integer[] order={0,1,2,3};Arrays.sort(order,(a,b)->Integer.compare(indexes[a],indexes[b]));for(int i:order)parents[i].addView(moved[i],Math.min(indexes[i],parents[i].getChildCount()),params[i]);prompt.setMinLines(3);prompt.setMaxLines(6);promptEditorOpen=false;rememberDraft();refreshCompactImage();});
        dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    private void modeLabel(Button b){b.setText(tagMode?"タグ":"文章");}
    private void showQuickImageOptions(){
        if(workspaceLocked())return;LinearLayout body=column();body.setPadding(dp(14),0,dp(14),dp(8));ScrollView sc=new ScrollView(this);sc.addView(body);
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle("画像設定").setView(sc).setPositiveButton("閉じる",null).create();
        optionRow(body,"画像サイズ",width.getText()+"×"+height.getText(),()->{dialog.dismiss();chooseImageRatio();});
        optionRow(body,"生成枚数",imageCount+"枚",()->{dialog.dismiss();chooseImageCount();});
        optionRow(body,"詳しい生成設定","回数・忠実度・シード",()->{dialog.dismiss();showImageSettings();});
        View line=new View(this);line.setBackgroundColor(LINE);body.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));
        optionRow(body,"元画像",imageSourcePath.isEmpty()?"なし":"設定済み",()->{dialog.dismiss();chooseImageSource();});
        optionRow(body,"参照画像",imageRefPath.isEmpty()?"なし":"設定済み",()->{dialog.dismiss();chooseReference();});
        optionRow(body,"追加モデル（LoRA）",imageLoras.length()+"件",()->{dialog.dismiss();manageLoras();});
        optionRow(body,"キャラクター・絵柄","登録・適用",()->{dialog.dismiss();showCharacterBook();});
        optionRow(body,"実行ログ","",()->{dialog.dismiss();showLogs();});
        dialog.show();
    }
    private void optionRow(LinearLayout body,String name,String value,Runnable action){Button b=button(body,name+(value.isEmpty()?"":"   "+value)+"　›",v->action.run());b.setTextSize(14);b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x15000000),round(Color.WHITE,8,0),null));b.setPadding(dp(8),dp(6),dp(8),dp(6));b.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(48)));}
    private void setMode(boolean pic){
        imageMode=pic;detach(prompt);if(pic){studioPromptHost.addView(prompt,new LinearLayout.LayoutParams(-1,-2));prompt.setBackground(round(Color.WHITE,12,0));prompt.setMinLines(4);prompt.setMaxLines(9);}else{chatPromptParent.addView(prompt,Math.min(chatPromptIndex,chatPromptParent.getChildCount()),chatPromptParams);prompt.setBackground(round(Color.WHITE,12,LINE));prompt.setMinLines(3);prompt.setMaxLines(6);}chatWorkspace.setVisibility(pic?View.GONE:View.VISIBLE);imageWorkspace.setVisibility(pic?View.VISIBLE:View.GONE);genTitle.setText(pic?"Image Studio":"Chat Studio");imageFooter.setVisibility(pic?View.VISIBLE:View.GONE);imagePromptToggle.setVisibility(pic?View.VISIBLE:View.GONE);tagModeButton.setVisibility(pic?View.VISIBLE:View.GONE);modelSourceButton.setVisibility(pic?View.GONE:View.VISIBLE);imageEmpty.setVisibility(pic&&!hasImage?View.VISIBLE:View.GONE);imageAdvanced.setVisibility(View.GONE);styleModeTabs();workBody.removeView(workResultCard);workBody.addView(workResultCard,1);
        model.setText(pic?imageModel:textModel);modelPicker.setText(shortModel(model.getText().toString())+"　⌄");refreshSourceButtons();if(pic)restoreImageSettings(imageModel);prompt.setText(pic?imageDraft:textDraft);prompt.setHint(pic?"プロンプトを入力（日本語・英語）":"メッセージを入力");prompt.setVisibility(View.VISIBLE);imagePromptPanel.setVisibility(View.VISIBLE);imagePromptSummary.setVisibility(View.GONE);textOptions.setVisibility(pic?View.GONE:View.VISIBLE);imageOptions.setVisibility(pic?View.VISIBLE:View.GONE);text.setVisibility(pic?View.GONE:View.VISIBLE);picture.setVisibility(pic?View.VISIBLE:View.GONE);chatHistory.setVisibility(!pic&&conversation.length()>0?View.VISIBLE:View.GONE);if(pic){ensureTags(false);renderTags();renderImageControls();refreshImageHistory(true);refreshCompactImage();if(studioScroll!=null)studioScroll.scrollTo(0,0);}else{imageThumbs.removeAllViews();imageSeedInfo.setVisibility(View.GONE);variationButton.setVisibility(View.GONE);restoreImageButton.setVisibility(View.GONE);}
    }
    private String shortModel(String id){int sep=id.indexOf("::");if(sep>=0)return shortModel(id.substring(0,sep))+" / "+id.substring(sep+2);int slash=id.lastIndexOf('/');return slash>=0?id.substring(slash+1):id;}
    private void styleModeTabs(){for(Button b:new Button[]{modeText,modeImage}){boolean selected=(b==modeImage)==imageMode;b.setTextColor(selected?Color.WHITE:INK);b.setBackground(round(selected?(imageMode?PURPLE:GREEN):0xfff0f3f9,13,0));}}
    private String imageSettingKey(String id){return "imageSettings.v1."+id;}
    private static final String[] COMPONENT_SLOTS={"base","text_encoder","text_encoder_2","text_encoder_3","vae"};
    private static final String[] COMPONENT_LABELS={"ベース構成（単体モデル用）","Text Encoder","Text Encoder 2","Text Encoder 3","VAE"};
    private boolean validComponentChoice(String slot,String value){
        if(value.isEmpty())return true;
        String[] parts=value.split("::",2);
        if(!parts[0].matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")||parts[0].contains(".."))return false;
        if(parts.length==1)return true;
        return !"base".equals(slot)&&!parts[1].isEmpty()&&!parts[1].startsWith("/")&&!parts[1].contains("..")&&parts[1].matches("[A-Za-z0-9_. /-]+")&&!parts[1].endsWith("/")&&(!parts[1].endsWith(".safetensors"))&&(!"vae".equals(slot)||!parts[1].endsWith(".gguf"));
    }
    private JSONObject cleanComponentChoices(JSONObject input){
        JSONObject out=new JSONObject();if(input==null)return out;
        for(String slot:COMPONENT_SLOTS){String value=input.optString(slot,"").trim();if(!value.isEmpty()&&validComponentChoice(slot,value))try{out.put(slot,value);}catch(Exception ignored){}}
        return out;
    }
    private void refreshComponentSummary(){
        if(studioComponentSummary==null)return;
        if(imageComponents.length()==0){studioComponentSummary.setText("自動構成 · 必要な部品をベースモデルから取得");return;}
        StringBuilder text=new StringBuilder();for(int i=0;i<COMPONENT_SLOTS.length;i++){String v=imageComponents.optString(COMPONENT_SLOTS[i]);if(!v.isEmpty()){if(text.length()>0)text.append('\n');text.append(COMPONENT_LABELS[i]).append(" · ").append(shortModel(v));}}
        studioComponentSummary.setText(text.toString());
    }
    private void resetComponentChoices(){
        if(imageDraftLocked())return;
        new StudioDialogBuilder(this).setTitle("モデル構成を自動に戻しますか？").setMessage("本体モデルは変更しません。").setNegativeButton("取消",null).setPositiveButton("自動に戻す",(d,w)->{imageComponents=new JSONObject();refreshComponentSummary();rememberDraft();}).show();
    }
    private void showComponentChoices(){
        if(imageDraftLocked())return;
        final String main=model.getText().toString().trim();
        LinearLayout body=column();body.setPadding(dp(16),dp(8),dp(16),dp(8));ScrollView scroll=new ScrollView(this);scroll.addView(body);
        caption(body,"本体："+shortModel(main));Button guideButton=button(body,"構成の自動確認・選び直し（CU不要）",v->{if(workspaceLocked()){toast("生成完了後に確認できます");return;}startImageGuide(main);});setStudioButtonIcon(guideButton,"check");caption(body,"空欄＝自動。owner/repo または owner/repo::フォルダ。Text Encoderは対応するGGUFファイルも指定できます。トークナイザーは元のモデルを維持します。同じアーキテクチャ・語彙の部品を使ってください。");
        EditText[] fields=new EditText[COMPONENT_SLOTS.length];
        for(int i=0;i<fields.length;i++){final int n=i;title(body,COMPONENT_LABELS[i],14);fields[i]=field(body,"自動選択",imageComponents.optString(COMPONENT_SLOTS[i]));fields[i].setSingleLine(true);if(i>0){Button browse=button(body,"リポジトリ内の部品を探す",v->browseComponentFiles(COMPONENT_SLOTS[n],fields[n],main));setStudioButtonIcon(browse,"search");}}
        caption(body,"ベース構成はGGUF・単体チェックポイント用。単独Safetensors部品とVAE GGUFはこの版では非対応です。");
        AlertDialog d=new StudioDialogBuilder(this).setTitle("モデル構成").setView(scroll).setNegativeButton("取消",null).setNeutralButton("全て自動",(dlg,w)->{if(!main.equals(model.getText().toString().trim()))return;imageComponents=new JSONObject();refreshComponentSummary();rememberDraft();}).setPositiveButton("適用",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn->{if(imageDraftLocked()||!main.equals(model.getText().toString().trim())){d.dismiss();return;}JSONObject next=new JSONObject();for(int i=0;i<fields.length;i++){String value=fields[i].getText().toString().trim();if(promptHelperRepo(value)){fields[i].setError("PUPはプロンプト補助モデルです。自動選択にしてください");return;}if(!validComponentChoice(COMPONENT_SLOTS[i],value)){fields[i].setError("owner/repo または対応する ::フォルダ / GGUF");return;}if(!value.isEmpty())try{next.put(COMPONENT_SLOTS[i],value);}catch(Exception ignored){}}imageComponents=next;refreshComponentSummary();rememberDraft();d.dismiss();}));d.show();
    }
    private void browseComponentFiles(String slot,EditText target,String main){
        String typed=target.getText().toString().trim();String id=(typed.isEmpty()?main:typed).split("::",2)[0];if(!validComponentChoice("base",id)||id.isEmpty()){toast("先にリポジトリIDを入力してください");return;}
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("部品を確認中").setMessage(id).setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{try{JSONObject info=request(hfRequest("https://huggingface.co/api/models/"+id),"GET",null);JSONArray siblings=info.optJSONArray("siblings");TreeSet<String> paths=new TreeSet<>();if(siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject f=siblings.optJSONObject(i);if(f==null)continue;String p=f.optString("rfilename");if(p.endsWith("/config.json"))paths.add(p.substring(0,p.length()-12));else if(!"vae".equals(slot)&&p.toLowerCase(Locale.ROOT).endsWith(".gguf")&&!p.contains("-of-"))paths.add(p);}
        ArrayList<String> values=new ArrayList<>();values.add(id);for(String p:paths){String value=id+"::"+p;if(validComponentChoice(slot,value))values.add(value);}ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();String[] labels=new String[values.size()];labels[0]="リポジトリ全体";for(int i=1;i<labels.length;i++)labels[i]=values.get(i).substring(id.length()+2);new StudioDialogBuilder(this).setTitle("部品を選択（互換性は生成時確認）").setItems(labels,(d,i)->target.setText(values.get(i))).setNegativeButton("取消",null).show();});
        }catch(Exception ex){ui(()->{if(!loading.isShowing())return;loading.dismiss();toast("部品一覧を取得できません");});}});
    }
    private void defaultImageSettings(String id){
        String lower=id.toLowerCase(Locale.US);boolean turbo=lower.contains("turbo");boolean xl=lower.contains("xl")||lower.contains("illustrious")||lower.contains("pony");boolean flux=lower.contains("flux");boolean schnell=lower.contains("schnell");boolean klein=lower.contains("flux.2")&&lower.contains("klein"),distilledKlein=klein&&!lower.contains("base");boolean sd3=lower.contains("stable-diffusion-3");
        boolean krea2=lower.contains("krea-2")||lower.contains("krea2");width.setText((xl&&!turbo)||flux||sd3||krea2?"1024":"512");height.setText(width.getText().toString());steps.setText(krea2?(turbo?"8":"28"):turbo||schnell||distilledKlein?"4":klein?"50":xl||flux?"30":"25");cfg.setText(krea2?(turbo?"0.0":"4.5"):distilledKlein?"1.0":klein?"4.0":turbo||schnell?"0.0":flux?"3.5":xl?"6.0":"7.0");seed.setText("-1");negative.setText("");imageSampler="Default";imageCount=1;imageLoras=new JSONArray();imageComponents=new JSONObject();qualityTags=false;if(imageCountButton!=null)renderImageControls();
    }
    private void restoreImageSettings(String id){
        defaultImageSettings(id);String raw=getPreferences(0).getString(imageSettingKey(id),"");
        try{JSONObject v=new JSONObject(raw);width.setText(v.getString("width"));height.setText(v.getString("height"));steps.setText(v.getString("steps"));cfg.setText(v.getString("cfg"));seed.setText(v.getString("seed"));negative.setText(v.optString("negative"));imageSampler=v.optString("sampler","Default");imageCount=v.optInt("count",1);if(imageCount!=1&&imageCount!=2&&imageCount!=4&&imageCount!=8)imageCount=1;imageStrength.setText(v.optString("strength","0.45"));qualityTags=v.optBoolean("qualityTags",false);tagMode=v.optBoolean("tagMode",true);JSONArray savedLoras=v.optJSONArray("loras");imageLoras=savedLoras==null?new JSONArray():savedLoras;imageComponents=cleanComponentChoices(v.optJSONObject("components"));renderImageControls();}catch(Exception ignored){}
    }
    private void saveImageSettings(String id){
        if(!validModel(id))return;
        try{JSONObject v=obj("width",width.getText().toString(),"height",height.getText().toString(),"steps",steps.getText().toString(),"cfg",cfg.getText().toString(),"seed",seed.getText().toString(),"negative",negative.getText().toString(),"sampler",imageSampler,"count",imageCount,"strength",imageStrength.getText().toString(),"qualityTags",qualityTags,"tagMode",tagMode,"loras",imageLoras,"components",imageComponents);getPreferences(0).edit().putString(imageSettingKey(id),v.toString()).apply();}catch(Exception ignored){}
    }
    private void selectModel(String id){if(imageMode&&promptHelperRepo(id)){guidePromptHelper();return;}if(imageMode&&ggufModel(id)&&!id.contains("::")){startImageGuide(id);return;}String maskW=width.getText().toString(),maskH=height.getText().toString();if(imageMode)saveImageSettings(model.getText().toString().trim());model.setText(id);modelPicker.setText(shortModel(id)+"　⌄");refreshSourceButtons();if(imageMode){restoreImageSettings(id);if("mask".equals(imageEditMode)){width.setText(maskW);height.setText(maskH);}}rememberDraft();refreshCompactImage();}
    private int ggufRequest=0;
    private final Map<String,String[]> ggufFiles=new HashMap<>();
    private boolean ggufCandidate(String path){String n=path.toLowerCase(Locale.ROOT);return n.endsWith(".gguf")&&!n.contains("text_encoder")&&!n.contains("clip")&&!n.contains("qwen3")&&!n.contains("tokenizer")&&!n.contains("lora")&&!n.contains("adapter")&&!n.contains("vae")&&!n.contains("-of-");}
    private void chooseGgufFile(String id){
        if(workspaceLocked()){toast("生成完了後にGGUFファイルを選択してください");return;}
        String[] cached=ggufFiles.get(id);if(cached!=null){showGgufFiles(id,cached);return;}
        final int requestId=++ggufRequest;final String origin=currentPage;
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("GGUFファイルを確認中").setMessage(shortModel(id)).setNegativeButton("取消",(d,w)->ggufRequest++).create();loading.setOnCancelListener(d->ggufRequest++);loading.show();
        catalog.execute(()->{try{TreeSet<String> names=new TreeSet<>();JSONObject info=request(new Request.Builder().url("https://huggingface.co/api/models/"+id),"GET",null);JSONArray rows=info.optJSONArray("siblings");if(rows!=null)for(int i=0;i<rows.length();i++){JSONObject item=rows.optJSONObject(i);if(item!=null){String name=item.optString("rfilename");if(ggufCandidate(name)&&validModel(id+"::"+name))names.add(name);}}
            if(names.isEmpty()){try(Response res=http.newCall(new Request.Builder().url("https://huggingface.co/api/models/"+id+"/tree/main?recursive=true").build()).execute()){if(res.isSuccessful()&&res.body()!=null){JSONArray tree=new JSONArray(res.body().string());for(int i=0;i<tree.length();i++){JSONObject item=tree.optJSONObject(i);if(item!=null){String name=item.optString("path");if(ggufCandidate(name)&&validModel(id+"::"+name))names.add(name);}}}}}
            if(names.isEmpty())throw new IOException("対応するGGUFファイルがありません");String[] files=names.toArray(new String[0]);ui(()->{if(isDestroyed()||requestId!=ggufRequest)return;loading.dismiss();ggufFiles.put(id,files);if(origin.equals(currentPage)&&!workspaceLocked())showGgufFiles(id,files);});
        }catch(Exception e){ui(()->{if(isDestroyed()||requestId!=ggufRequest)return;loading.dismiss();toast("GGUF確認失敗: "+e.getMessage());});}});
    }
    private int ggufRank(String file){String f=file.toUpperCase(Locale.ROOT);if(f.contains("Q4_K_M"))return 0;if(f.contains("Q5_K_M"))return 1;if(f.contains("Q6_K"))return 2;if(f.contains("Q8_0"))return 3;if(f.contains("BF16")||f.contains("F16"))return 9;return 5;}
    private void showGgufFiles(String id,String[] original){String[] files=original.clone();Arrays.sort(files,Comparator.comparingInt(this::ggufRank).thenComparing(Comparator.naturalOrder()));String[] labels=new String[files.length];for(int i=0;i<files.length;i++){String name=files[i].substring(files[i].lastIndexOf('/')+1);String upper=name.toUpperCase(Locale.ROOT);labels[i]=name+(upper.contains("Q4_K_M")?"  · 軽量・推奨":upper.contains("Q5_K_M")?"  · バランス":upper.contains("BF16")||upper.contains("F16")?"  · 非量子化・重い":"");}new StudioDialogBuilder(this).setTitle("GGUFファイルを選択").setItems(labels,(d,i)->{if(workspaceLocked())return;String selected=id+"::"+files[i];addModel(selected,true);openMode(true);selectModel(selected);}).setNegativeButton("取消",null).show();}
    private void chooseModel(){if(imageDraftLocked())return;String[] ids=models(imageMode).toArray(new String[0]);String[] names=new String[ids.length+1];for(int i=0;i<ids.length;i++)names[i]=shortModel(ids[i]);names[ids.length]="モデルを探す・追加";new StudioDialogBuilder(this).setTitle("モデルを選択").setItems(names,(d,i)->{if(i==ids.length){if(workspaceLocked()){toast("生成完了後に新しいモデルを追加できます");return;}libraryImages=imageMode;libraryVideo=false;showPage("library");}else selectModel(ids[i]);}).setNegativeButton("取消",null).show();}
    private void rememberDraft(){if(imageMode){imageModel=model.getText().toString().trim();imageDraft=prompt.getText().toString();saveDraftPromptBlocks();saveImageSettings(imageModel);getPreferences(0).edit().putString("imageDraft.v2",imageDraft).putString("imageSource.v2",imageSourcePath).putString("imageMask.v2",imageMaskPath).putString("imageEditMode.v2",imageEditMode).putString("regionPrompt.v1",imageRegionPrompt).putBoolean("regionUseBase.v1",regionUseBase).putString("imageRef.v1",imageRefPath).putString("imageRefType.v1",imageRefType).putFloat("imageRefScale.v1",(float)imageRefScale).apply();}else{textModel=model.getText().toString().trim();textDraft=prompt.getText().toString();}getPreferences(0).edit().putString("textModel",textModel).putString("imageModel",imageModel).apply();}
    private boolean draftEditableDuringGeneration(){JSONObject work=activeWork;return executing&&imageMode&&!videoMode&&!videoJob&&specialJob.isEmpty()&&work!=null&&"image".equals(work.optString("type"));}
    private boolean imageDraftLocked(){return workspaceLocked()&&!draftEditableDuringGeneration();}
    private boolean workspaceLocked(){return executing||busy||authPending||gpuDialog||storageBusy||queuedCode!=null;}
    private void openMode(boolean pic){if(videoMode||pic!=imageMode){if(workspaceLocked()){toast("処理中は生成モードを変更できません");showPage(videoMode?"video":"work");return;}if(!videoMode)rememberDraft();videoMode=false;if(pic!=imageMode){parentWork="";setMode(pic);output.setText("");image.setImageDrawable(null);image.setVisibility(View.GONE);hasImage=false;saveImage.setVisibility(View.GONE);animateImage.setVisibility(View.GONE);clearImageResults();if(pic)refreshImageHistory(true);}}showPage("work");}
    private void openVideo(){if(!videoMode&&workspaceLocked()){toast("処理中は生成モードを変更できません");showPage("work");return;}if(!videoMode){rememberDraft();parentWork="";}videoMode=true;showPage("video");}
    private void animateCurrentImage(){if(workspaceLocked()||!(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable))return;Bitmap source=((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap();setVideoSource(source);videoFromImage=true;if(videoTextOnly(videoModel))videoModel=WAN22;applyVideoPreset(1);renderVideoMode();openVideo();parentWork=selectedWork;}
    private void showPage(String key){boolean changed=!key.equals(currentPage);if(changed){View focus=getCurrentFocus();if(focus!=null){((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(),0);focus.clearFocus();}if(shellRoot!=null)shellRoot.requestFocus();}currentPage=key;if(quickGpu!=null)softButton(quickGpu,pageColor(key));if(globalBar!=null)globalBar.setVisibility("work".equals(key)&&imageMode?View.GONE:View.VISIBLE);for(Map.Entry<String,View> e:pages.entrySet())e.getValue().setVisibility(e.getKey().equals(key)?View.VISIBLE:View.GONE);for(Map.Entry<String,Button> e:nav.entrySet()){boolean selected=e.getKey().equals(key)||("gen".equals(e.getKey())&&("work".equals(key)||"video".equals(key)));int navColor=pageColor(key);e.getValue().setTextColor(selected?navColor:MUTED);e.getValue().setBackground(round(selected?softTint(navColor):0xffffffff,13,0));}if(videoView!=null&&!"video".equals(key)&&videoView.isPlaying())videoView.pause();if(changed&&!"library".equals(key)&&pages.get(key) instanceof ScrollView){ScrollView sv=(ScrollView)pages.get(key);sv.post(()->sv.scrollTo(0,0));}if("library".equals(key)&&(!libraryRendered||!libraryRenderedMode.equals(libraryModeKey())))renderLibrary();if("works".equals(key))renderWorks();if("work".equals(key)&&imageMode){if(changed)refreshImageHistory(!hasImage);renderImageControls();}if("runtime".equals(key))refreshRuntimeInfo();if(bottomNav!=null)bottomNav.invalidate();}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private void renderImageControls(){
        if(imageCountButton==null)return;imageCountButton.setText(imageCount+"枚　⌄");picture.setText(imageCount+"枚生成する");if(imageRatioButton!=null)imageRatioButton.setText(width.getText()+"×"+height.getText()+"　⌄");
        imageSamplerButton.setText("生成方式："+("Default".equals(imageSampler)?"自動":imageSampler)+"　⌄");
        boolean source=!imageSourcePath.isEmpty()&&new File(getFilesDir(),imageSourcePath).isFile();
        if(imageReferenceButton!=null){boolean ref=validInput(imageRefPath);imageReferenceButton.setText(ref?("face".equals(imageRefType)?"人物参照":"絵柄参照")+"　⌄":"＋ 参照画像");imageReferencePreview.setVisibility(ref?View.VISIBLE:View.GONE);if(!java.util.Objects.equals(imageReferencePreview.getTag(),ref?imageRefPath:"")){imageReferencePreview.setTag(ref?imageRefPath:"");imageReferencePreview.setImageBitmap(ref?decodeSmall(new File(getFilesDir(),imageRefPath),240):null);}imageLoraButton.setText(imageLoras.length()>0?"追加モデル "+imageLoras.length()+"件　⌄":"＋ 追加モデル");}imageSourceButton.setText(source?("mask".equals(imageEditMode)?"部分修正の元画像":"元画像を変更・解除"):"＋ 元画像を使う");imageSourcePreview.setVisibility(source?View.VISIBLE:View.GONE);imageStrength.setVisibility(source?View.VISIBLE:View.GONE);
        if(!java.util.Objects.equals(imageSourcePreview.getTag(),source?imageSourcePath:"")){imageSourcePreview.setTag(source?imageSourcePath:"");imageSourcePreview.setImageBitmap(source?decodeSmall(new File(getFilesDir(),imageSourcePath),480):null);}refreshCompactImage();
    }
    private void chooseImageCount(){if(workspaceLocked())return;int[] counts={1,2,4,8};new StudioDialogBuilder(this).setTitle("生成枚数").setItems(new String[]{"1枚","2枚","4枚","8枚"},(d,i)->{imageCount=counts[i];renderImageControls();}).show();}
    private void chooseSampler(){if(workspaceLocked())return;new StudioDialogBuilder(this).setTitle("Sampler（SD / SDXL）").setItems(SAMPLERS,(d,i)->{imageSampler=SAMPLERS[i];renderImageControls();}).show();}
    private void chooseImageRatio(){if(workspaceLocked())return;new StudioDialogBuilder(this).setTitle("画像サイズ").setItems(new String[]{"縦長 · 832 × 1216","正方形 · 1024 × 1024","横長 · 1216 × 832","軽量 · 512 × 512"},(d,i)->{int[][] values={{832,1216},{1024,1024},{1216,832},{512,512}};width.setText(""+values[i][0]);height.setText(""+values[i][1]);renderImageControls();}).show();}
    private void renderTagsLegacy(){
        if(tagSuggestions==null)return;tagSuggestions.removeAllViews();String value=prompt.getText().toString();String prefix=value.substring(value.lastIndexOf(',')+1).trim().toLowerCase(Locale.US);if(prefix.isEmpty())return;
        int count=0;for(String tag:TAGS)if(tag.startsWith(prefix)&&!tag.equals(prefix)){
            Button chip=button(tagSuggestions,tag,v->{if(workspaceLocked())return;String old=prompt.getText().toString();int comma=old.lastIndexOf(',');tagEditing=true;prompt.setText((comma>=0?old.substring(0,comma+1)+" ":"")+tag+", ");prompt.setSelection(prompt.length());tagEditing=false;renderTags();});chip.setTextSize(12);if(++count==7)break;
        }
    }
    private void initTagDictionary(){
        String data="1girl=女の子,1boy=男の子,solo=一人,2girls=女の子二人,2boys=男の子二人,adult=成人,original character=オリジナルキャラクター,long hair=長い髪,short hair=短い髪,medium hair=ミディアムヘア,very long hair=とても長い髪,ponytail=ポニーテール,twintails=ツインテール,braid=三つ編み,bob cut=ボブ,silver hair=銀髪,white hair=白髪,black hair=黒髪,brown hair=茶髪,blonde hair=金髪,blue hair=青髪,pink hair=ピンク髪,red hair=赤髪,blue eyes=青い目,green eyes=緑の目,red eyes=赤い目,brown eyes=茶色の目,purple eyes=紫の目,heterochromia=オッドアイ,glasses=眼鏡,smile=笑顔,grin=にっこり,closed eyes=目を閉じる,crying=泣く,tears=涙,serious=真剣,surprised=驚き,blush=頬を赤らめる,looking at viewer=こちらを見る,looking away=目をそらす,dress=ドレス,white dress=白いドレス,school uniform=制服,jacket=ジャケット,hoodie=パーカー,coat=コート,long sleeves=長袖,short sleeves=半袖,long skirt=ロングスカート,boots=ブーツ,sneakers=スニーカー,ribbon=リボン,hat=帽子,scarf=マフラー,sitting=座る,standing=立つ,walking=歩く,running=走る,jumping=跳ぶ,arms crossed=腕組み,hand on hip=腰に手,dynamic pose=動きのあるポーズ,peace sign=ピース,wind=風,night=夜,day=昼,sunset=夕焼け,sunrise=朝焼け,rain=雨,snow=雪,forest=森,mountains=山,cityscape=街並み,street=通り,indoors=室内,outdoors=屋外,library=図書館,ruins=廃墟,flowers=花,flower field=花畑,blue sky=青空,cloudy sky=曇り空,starry sky=星空,moon=月,ocean=海,beach=浜辺,simple background=シンプルな背景,white background=白い背景,black background=黒い背景,cinematic lighting=映画的な光,soft lighting=柔らかい光,backlighting=逆光,rim lighting=輪郭光,volumetric lighting=立体的な光,dramatic lighting=ドラマチックな光,bokeh=玉ボケ,depth of field=被写界深度,anime style=アニメ風,watercolor=水彩,lineart=線画,oil painting=油絵,sketch=スケッチ,monochrome=モノクロ,pastel colors=パステルカラー,vibrant colors=鮮やかな色,masterpiece=傑作,best quality=最高品質,high quality=高品質,highly detailed=精細,portrait=人物画,upper body=上半身,full body=全身,close-up=接写,wide shot=広い構図,from above=上から,from below=下から,from side=横から,from behind=後ろから,dutch angle=傾いた構図,centered composition=中央構図,low quality=低品質,bad anatomy=人体の崩れ,bad hands=手の崩れ,extra fingers=指が多い,blurry=ぼやけ,watermark=透かし,text=文字";
        for(String part:data.split(",")){String[] pair=part.split("=",2);if(pair.length==2)tagDictionary.put(pair[0],pair[1]);}studioTags=new StudioTags(tagDictionary);
    }
    private void toggleImagePrompt(){
        boolean show=prompt.getVisibility()!=View.VISIBLE;prompt.setVisibility(show?View.VISIBLE:View.GONE);imagePromptPanel.setVisibility(show?View.VISIBLE:View.GONE);imagePromptSummary.setVisibility(show?View.GONE:View.VISIBLE);imagePromptToggle.setText(show?"描きたい内容　⌄":"描きたい内容　›");updatePromptSummary();
    }
    private void updatePromptSummary(){if(compactPrompt!=null&&imageMode)refreshCompactImage();if(imagePromptSummary!=null){String p=prompt.getText().toString().trim();imagePromptSummary.setText(p.length()>150?p.substring(0,150)+"…":p.isEmpty()?"未入力":p);}}
    private void applyTagText(String value){tagEditing=true;prompt.setText(value);prompt.setSelection(prompt.length());tagEditing=false;renderTags();updatePromptSummary();}
    private void addTag(String tag,boolean replace){
        if(imageDraftLocked())return;String old=prompt.getText().toString();int comma=old.lastIndexOf(',');if(replace)old=comma>=0?old.substring(0,comma):"";applyTagText(combineTags(old,tag)+", ");
    }
    private ArrayList<String> currentTags(){ArrayList<String> tags=new ArrayList<>();String value=prompt.getText().toString();int start=0,brace=0,paren=0;for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c=='\\'&&i+1<value.length()&&dynamicEscape(value.charAt(i+1))){i++;continue;}if(c=='{')brace++;else if(c=='}'&&brace>0)brace--;else if(c=='(')paren++;else if(c==')'&&paren>0)paren--;if(c==','&&brace==0&&paren==0){String tag=value.substring(start,i).trim();if(!tag.isEmpty())tags.add(tag);start=i+1;}}String last=value.substring(start).trim();if(!last.isEmpty())tags.add(last);return tags;}
    private void editTag(int i){
        if(imageDraftLocked())return;ArrayList<String> tags=currentTags();if(i<0||i>=tags.size())return;String tag=tags.get(i);
        new StudioDialogBuilder(this).setTitle(tag).setItems(new String[]{"編集","前へ移動","後ろへ移動","削除","強調（1.2倍）","弱調（0.8倍）"},(d,n)->{
            if(n==0){EditText e=new EditText(this);e.setText(tag);new StudioDialogBuilder(this).setTitle("タグを編集").setView(e).setPositiveButton("保存",(a,b)->{String t=e.getText().toString().trim();if(!t.isEmpty())tags.set(i,t);applyTagText(String.join(", ",tags));}).setNegativeButton("取消",null).show();return;}
            if(n==1&&i>0)Collections.swap(tags,i,i-1);if(n==2&&i+1<tags.size())Collections.swap(tags,i,i+1);if(n==3)tags.remove(i);if(n==4||n==5){String base=tag.replaceFirst("^\\((.*):[0-9.]+\\)$","$1");tags.set(i,"("+base+":"+(n==4?"1.2":"0.8")+")");}applyTagText(String.join(", ",tags));
        }).show();
    }
    private void ensureTags(boolean force){
        if(studioTags==null||tagLoading||!force&&tagAttempted)return;tagAttempted=true;tagLoading=true;tagStatus="辞書を準備中…";if(studioDictionaryStatus!=null)studioDictionaryStatus.setText(tagStatus);
        if(tagRefresh!=null)tagRefresh.run();
        tagWorker.execute(()->{String state;try{studioTags.load(getFilesDir(),http,force);state=String.format(Locale.JAPAN,"%,d件のタグ",studioTags.size());}catch(Exception e){state="辞書取得失敗 · 再試行できます";}String finalState=state;ui(()->{if(isDestroyed())return;tagLoading=false;tagStatus=finalState;if(studioDictionaryStatus!=null)studioDictionaryStatus.setText(tagStatus);if(tagRefresh!=null)tagRefresh.run();if(imageMode)renderTags();});});
    }
    private String currentTagQuery(EditText target){String s=target.getText().toString();int cursor=target.getSelectionStart();if(cursor<0)cursor=s.length();int brace=0;for(int i=0;i<cursor;i++){char c=s.charAt(i);if(c=='\\'&&i+1<cursor&&dynamicEscape(s.charAt(i+1))){i++;continue;}if(c=='{')brace++;else if(c=='}'&&brace>0)brace--;}if(brace>0)return "";int start=s.lastIndexOf(',',Math.max(-1,cursor-1))+1;String q=s.substring(start,cursor).trim();return q.contains("{")||q.contains("}")||q.contains("|")?"":q;}
    private void insertStudioTag(EditText target,String tag,boolean replace){
        if(imageDraftLocked())return;String old=target.getText().toString();int cursor=target.getSelectionStart();if(cursor<0)cursor=old.length();if(!replace)cursor=old.length();int start=replace?old.lastIndexOf(',',cursor-1)+1:cursor;int end=replace?old.indexOf(',',cursor):cursor;if(end<0)end=old.length();
        if(replace&&end<old.length())end++;
        String prefix=old.substring(0,start).trim(),suffix=old.substring(end).trim();if(!prefix.isEmpty()&&!prefix.endsWith(","))prefix+=",";
        String front=(prefix.isEmpty()?"":prefix+" ")+tag+", ";String value=front+suffix;
        tagEditing=true;target.setText(value);target.setSelection(Math.min(front.length(),target.length()));tagEditing=false;renderTags();rememberDraft();
    }
    private void renderTags(){
        if(tagSuggestions==null||tagChips==null)return;tagSuggestions.removeAllViews();tagChips.removeAllViews();tagModeButton.setText(tagMode?"タグ入力":"文章入力");qualityButton.setText(qualityTags?"品質タグ：オン":"品質タグ：オフ");
        if(tagSuggestionScroll!=null)tagSuggestionScroll.setVisibility(View.GONE);
        int version=++inlineTagVersion;if(tagDebounce!=null)clock.removeCallbacks(tagDebounce);if(!imageMode||!tagMode||studioTags==null)return;
        String q=currentTagQuery(prompt);if(q.isEmpty())return;
        tagDebounce=()->tagWorker.execute(()->{List<StudioTags.Tag> found=studioTags.search(q,-1,8);ui(()->{
            if(isDestroyed()||version!=inlineTagVersion||!imageMode||!tagMode||!q.equals(currentTagQuery(prompt)))return;
            tagSuggestions.removeAllViews();for(StudioTags.Tag t:found){if(StudioTags.normalize(t.name).equals(StudioTags.normalize(q)))continue;Button chip=button(tagSuggestions,t.ja.isEmpty()?t.name:t.name+" · "+t.ja,v->insertStudioTag(prompt,t.name,true));compactButton(chip,32);chip.setTextSize(11);chip.setTextColor(PURPLE);chip.setBackground(round(STUDIO_ACCENT,9,0));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(32));lp.rightMargin=dp(5);chip.setLayoutParams(lp);}
            tagSuggestionScroll.setVisibility(tagSuggestions.getChildCount()==0?View.GONE:View.VISIBLE);
        });});clock.postDelayed(tagDebounce,150);
    }
    private void browseTags(){browseTags(prompt);}
    private void browseTags(EditText target){
        if(imageDraftLocked())return;
        LinearLayout body=column();body.setPadding(dp(16),dp(4),dp(16),dp(8));
        EditText q=field(body,"日本語・英語・別名で検索","");q.setSingleLine(true);q.setBackground(round(0xfff3f0f7,12,0));LinearLayout translateBar=row();body.addView(translateBar);TextView translateQuery=studioText(translateBar,"日 → 英で検索",12,PURPLE,true);translateQuery.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);translateQuery.setPadding(0,dp(4),dp(8),dp(4));translateQuery.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(32)));
        LinearLayout info=row();body.addView(info);TextView state=studioText(info,tagStatus,11,STUDIO_MUTED,false);state.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));TextView reload=studioLink(info,"辞書更新",()->ensureTags(true));reload.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(34)));
        HorizontalScrollView categoriesScroll=new HorizontalScrollView(this);categoriesScroll.setHorizontalScrollBarEnabled(false);LinearLayout categories=row();categoriesScroll.addView(categories);body.addView(categoriesScroll);
        int[] codes={-1,0,4,3,1,5};String[] names={"すべて","一般","キャラクター","作品","作者","その他"};int[] category={-1};ArrayList<Button> chips=new ArrayList<>();
        LinearLayout list=column();ScrollView scroll=new ScrollView(this);scroll.addView(list);body.addView(scroll,new LinearLayout.LayoutParams(-1,dp(300)));
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle(target==negative?"ネガティブタグを追加":"タグを検索").setView(body).setPositiveButton("完了",null).create();
        Runnable[] pending={null};boolean[] open={true};Runnable refresh=()->{
            state.setText(tagStatus);reload.setEnabled(!tagLoading);translateQuery.setVisibility(StudioTags.japanese(q.getText().toString())?View.VISIBLE:View.GONE);if(pending[0]!=null)clock.removeCallbacks(pending[0]);String query=q.getText().toString().trim();int selected=category[0],version=++tagSearchVersion;
            pending[0]=()->tagWorker.execute(()->{List<StudioTags.Tag> hits=studioTags.search(query,selected,60);ui(()->{
                if(!open[0]||isDestroyed()||version!=tagSearchVersion)return;list.removeAllViews();
                if(hits.isEmpty()){studioText(list,tagLoading?"辞書を読み込み中…":"該当するタグがありません",13,STUDIO_MUTED,false);}
                for(StudioTags.Tag t:hits){
                    LinearLayout item=row();item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(8),dp(9),dp(6),dp(9));list.addView(item,new LinearLayout.LayoutParams(-1,-2));LinearLayout texts=column();item.addView(texts,new LinearLayout.LayoutParams(0,-2,1));studioText(texts,t.name,14,INK,true);
                    if(!t.ja.isEmpty())studioText(texts,t.ja,12,STUDIO_MUTED,false);
                    if(t.posts>0)studioText(texts,String.format(Locale.JAPAN,"%,d 件",t.posts),10,STUDIO_MUTED,false);
                    TextView plus=studioText(item,"＋",20,PURPLE,true);plus.setGravity(Gravity.CENTER);plus.setLayoutParams(new LinearLayout.LayoutParams(dp(36),dp(36)));item.setBackground(round(0xfff6f4f8,9,0));item.setOnClickListener(v->{insertStudioTag(target,t.name,false);toast(t.name+" を追加");});plus.setOnClickListener(v->item.performClick());studioGap(list,4);
                }
                
                if(!query.isEmpty()&&!StudioTags.japanese(query)){TextView custom=studioText(list,"＋ 入力した語句を追加",13,PURPLE,true);custom.setPadding(dp(8),dp(12),dp(8),dp(12));custom.setOnClickListener(v->insertStudioTag(target,query,false));}
            });});clock.postDelayed(pending[0],100);
        };
        for(int i=0;i<codes.length;i++){int value=codes[i];Button chip=button(categories,names[i],v->{category[0]=value;for(Button x:chips)styleStudioChip(x,((Integer)x.getTag())==value);refresh.run();});compactButton(chip,34);chip.setTag(value);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(34));lp.rightMargin=dp(5);chip.setLayoutParams(lp);chips.add(chip);styleStudioChip(chip,value==-1);}
        q.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int b,int c){}public void onTextChanged(CharSequence s,int a,int b,int c){refresh.run();}public void afterTextChanged(android.text.Editable e){}});
        TextView credit=studioText(body,"辞書: Danbooru / PYU224 tagdb-updater",10,STUDIO_MUTED,false);credit.setOnClickListener(v->startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(StudioTags.SOURCE))));
        translateQuery.setOnClickListener(v->{String original=q.getText().toString().trim();translateJapanese(original,result->{if(open[0]&&original.equals(q.getText().toString().trim()))q.setText(result);});});tagRefresh=refresh;dialog.setOnDismissListener(d->{open[0]=false;if(tagRefresh==refresh)tagRefresh=null;if(pending[0]!=null)clock.removeCallbacks(pending[0]);tagSearchVersion++;});dialog.show();ensureTags(false);refresh.run();
    }
    private void translateJapanese(String original,java.util.function.Consumer<String> done){
        if(translating){toast("翻訳を処理中です");return;}
        if(!StudioTags.japanese(original)){toast("日本語を入力してください");return;}
        if(jaTranslator==null){com.google.mlkit.nl.translate.TranslatorOptions options=new com.google.mlkit.nl.translate.TranslatorOptions.Builder().setSourceLanguage(com.google.mlkit.nl.translate.TranslateLanguage.JAPANESE).setTargetLanguage(com.google.mlkit.nl.translate.TranslateLanguage.ENGLISH).build();jaTranslator=com.google.mlkit.nl.translate.Translation.getClient(options);}
        translating=true;toast("翻訳を準備中（初回は翻訳データを取得）");
        jaTranslator.downloadModelIfNeeded(new com.google.mlkit.common.model.DownloadConditions.Builder().build()).addOnSuccessListener(v->{if(isDestroyed()){translating=false;return;}jaTranslator.translate(original).addOnSuccessListener(result->{translating=false;if(!isDestroyed())done.accept(result);}).addOnFailureListener(e->{translating=false;if(!isDestroyed())toast("翻訳失敗："+e.getClass().getSimpleName());});}).addOnFailureListener(e->{translating=false;if(!isDestroyed())toast("翻訳データ取得失敗。通信状態を確認してください");});
    }
    private void translateField(EditText target){
        String original=target.getText().toString();if(!StudioTags.japanese(original)){toast("日本語の入力がありません");return;}
        translateJapanese(original,result->{if(imageDraftLocked()||!original.equals(target.getText().toString())){toast("入力が変わったため、翻訳を適用しませんでした");return;}
            LinearLayout body=column();body.setPadding(dp(18),dp(4),dp(18),dp(8));studioText(body,"翻訳結果（機械翻訳）",12,STUDIO_MUTED,true);EditText translated=field(body,"英語",result);translated.setMinLines(3);studioText(body,"端末内の機械翻訳（ML Kit） · タグや固有名詞は確認してください",11,STUDIO_MUTED,false);
            new StudioDialogBuilder(this).setTitle("日本語 → 英語").setView(body).setNegativeButton("取消",null).setPositiveButton("適用",(d,i)->{if(imageDraftLocked()||!original.equals(target.getText().toString()))return;target.setText(translated.getText());renderTags();rememberDraft();}).show();
        });
    }
    private JSONObject promptPresets(boolean neg){
        String key=neg?"negativePresets.v2":"positivePresets.v2";
        try{JSONObject out=new JSONObject(getPreferences(0).getString(key,"{}"));if(!getPreferences(0).getBoolean("promptPresetsMigrated.v2",false)){migratePromptPresets();return new JSONObject(getPreferences(0).getString(key,"{}"));}return out;}catch(Exception e){return new JSONObject();}
    }
    private void migratePromptPresets(){
        try{JSONObject old=new JSONObject(getPreferences(0).getString("promptParts.v1","{}")),p=new JSONObject(getPreferences(0).getString("positivePresets.v2","{}")),n=new JSONObject(getPreferences(0).getString("negativePresets.v2","{}"));Iterator<String> keys=old.keys();while(keys.hasNext()){String key=keys.next();JSONObject part=old.optJSONObject(key);if(part==null)continue;String pos=part.optString("prompt"),neg=part.optString("negative");if(!pos.isEmpty()&&!p.has(key))p.put(key,pos);if(!neg.isEmpty()&&!n.has(key))n.put(key,neg);}getPreferences(0).edit().putString("positivePresets.v2",p.toString()).putString("negativePresets.v2",n.toString()).putBoolean("promptPresetsMigrated.v2",true).apply();}catch(Exception ignored){}
    }
    private void persistPromptPresets(boolean neg,JSONObject presets){getPreferences(0).edit().putString(neg?"negativePresets.v2":"positivePresets.v2",presets.toString()).apply();}
    private void savePromptPreset(boolean neg){savePromptPreset(neg?negative:prompt,neg);}
    private void savePromptPreset(EditText target,boolean neg){
        if(imageDraftLocked())return;String value=target.getText().toString().trim();if(value.isEmpty()){toast("保存する内容を入力してください");return;}
        LinearLayout body=column();body.setPadding(dp(18),0,dp(18),dp(8));EditText name=field(body,"プリセット名","");EditText content=field(body,neg?"ネガティブプロンプト":"プロンプト",value);content.setMinLines(3);
        AlertDialog d=new StudioDialogBuilder(this).setTitle(neg?"ネガティブプロンプトを保存":"プロンプトを保存").setView(body).setPositiveButton("保存",null).setNegativeButton("取消",null).create();d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String key=name.getText().toString().trim(),text=content.getText().toString().trim();if(key.isEmpty()||text.isEmpty()){toast("名前と内容を入力してください");return;}JSONObject presets=promptPresets(neg);Runnable save=()->{try{presets.put(key,text);persistPromptPresets(neg,presets);toast("保存しました");d.dismiss();}catch(Exception e){toast("保存失敗");}};if(presets.has(key))new StudioDialogBuilder(this).setTitle("同名のプリセットを上書きしますか？").setNegativeButton("取消",null).setPositiveButton("上書き",(a,b)->save.run()).show();else save.run();});
    }
    private void showPromptPresets(boolean neg){showPromptPresets(neg?negative:prompt,neg);}
    private void showPromptPresets(EditText target,boolean neg){
        if(imageDraftLocked())return;JSONObject presets=promptPresets(neg);ArrayList<String> names=new ArrayList<>();presets.keys().forEachRemaining(names::add);Collections.sort(names);if(names.isEmpty()){toast("保存済みプリセットがありません");return;}
        LinearLayout body=column();body.setPadding(dp(16),0,dp(16),dp(8));ScrollView scroll=new ScrollView(this);scroll.addView(body);AlertDialog d=new StudioDialogBuilder(this).setTitle(neg?"ネガティブプリセット":"プロンプトプリセット").setView(scroll).setPositiveButton("閉じる",null).create();
        for(String name:names){LinearLayout item=column();item.setPadding(dp(12),dp(10),dp(12),dp(10));item.setBackground(round(STUDIO_PANEL,12,0));body.addView(item);studioText(item,name,15,INK,true);TextView preview=studioText(item,presets.optString(name),12,STUDIO_MUTED,false);preview.setMaxLines(3);preview.setEllipsize(android.text.TextUtils.TruncateAt.END);LinearLayout actions=row();item.addView(actions);for(String action:new String[]{"追加","置換","削除"}){TextView link=studioLink(actions,action,()->{if("削除".equals(action)){new StudioDialogBuilder(this).setTitle(name+" を削除しますか？").setNegativeButton("取消",null).setPositiveButton("削除",(a,b)->{presets.remove(name);persistPromptPresets(neg,presets);d.dismiss();}).show();return;}target.setText("追加".equals(action)?combineTags(target.getText().toString(),presets.optString(name)):presets.optString(name));renderTags();rememberDraft();d.dismiss();});link.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));}studioGap(body,8);}
        d.show();
    }
    private void sliderSetting(LinearLayout body,String name,EditText target,int min,int max,double scale,String help){
        LinearLayout r=row();body.addView(r);TextView label=title(r,name,14);label.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));EditText exact=field(r,"",target.getText().toString());exact.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);exact.setLayoutParams(new LinearLayout.LayoutParams(dp(85),-2));
        SeekBar seek=new SeekBar(this);seek.setMax(max-min);body.addView(seek);caption(body,help);try{seek.setProgress((int)Math.max(0,Math.min(max-min,Math.round(Double.parseDouble(exact.getText().toString())*scale)-min)));}catch(Exception ignored){}
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int v,boolean from){if(!from)return;String n=scale==1?""+(v+min):String.format(Locale.US,"%.2f",(v+min)/scale);exact.setText(n);target.setText(n);}});
        exact.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int b,int c){}public void onTextChanged(CharSequence s,int a,int b,int c){try{double v=Double.parseDouble(s.toString());if(Double.isFinite(v)&&v*scale>=min&&v*scale<=max){target.setText(s);seek.setProgress((int)Math.round(v*scale)-min);}}catch(Exception ignored){}}public void afterTextChanged(android.text.Editable e){}});
    }
    private void showImageSettings(){
        if(workspaceLocked())return;LinearLayout body=column();body.setPadding(dp(16),dp(4),dp(16),dp(10));ScrollView sc=new ScrollView(this);sc.addView(body);
        sliderSetting(body,"描き込み回数",steps,1,100,1,"少ないほど速い。多ければ高品質になるとは限りません。");
        sliderSetting(body,"指示への忠実度",cfg,0,300,10,"モデルに合った値を使ってください。");
        if(!imageSourcePath.isEmpty())sliderSetting(body,"元画像からの変化量",imageStrength,5,100,100,"小さいほど元画像に近い。");
        CheckBox fixed=new CheckBox(this);fixed.setText("シード値を固定");fixed.setChecked(!"-1".equals(seed.getText().toString()));body.addView(fixed);EditText exact=field(body,"シード値",fixed.isChecked()?seed.getText().toString():"");exact.setInputType(InputType.TYPE_CLASS_NUMBER);exact.setEnabled(fixed.isChecked());fixed.setOnCheckedChangeListener((b,on)->{exact.setEnabled(on);if(!on)seed.setText("-1");else{JSONObject item=readWork(selectedWork);String s=item==null?"0":item.optString("seed","0");exact.setText(s);seed.setText(s);}});
        exact.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int b,int c){}public void onTextChanged(CharSequence s,int a,int b,int c){if(fixed.isChecked())try{if(Long.parseLong(s.toString())>=0)seed.setText(s);}catch(Exception ignored){}}public void afterTextChanged(android.text.Editable e){}});
        Button sampler=button(body,"生成方式："+imageSampler,v->new StudioDialogBuilder(this).setTitle("生成方式（SD / SDXL）").setItems(SAMPLERS,(d,i)->{imageSampler=SAMPLERS[i];renderImageControls();}).show());
        button(body,"画像の幅・高さを指定",v->{LinearLayout sizes=column();EditText w=field(sizes,"幅",width.getText().toString()),h=field(sizes,"高さ",height.getText().toString());w.setInputType(InputType.TYPE_CLASS_NUMBER);h.setInputType(InputType.TYPE_CLASS_NUMBER);new StudioDialogBuilder(this).setTitle("画像サイズ（px）").setView(sizes).setPositiveButton("適用",(d,i)->{width.setText(w.getText());height.setText(h.getText());renderImageControls();}).setNegativeButton("取消",null).show();});
        button(body,"モデルの取得元",v->chooseModelSource(model.getText().toString().trim()));
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle("生成設定").setView(sc).setPositiveButton("完了",(d,i)->{saveImageSettings(model.getText().toString());renderImageControls();}).setNeutralButton("推奨に戻す",(d,i)->{defaultImageSettings(model.getText().toString());saveImageSettings(model.getText().toString());renderImageControls();}).create();dialog.show();
    }
    private void savePromptPart(){
        if(workspaceLocked())return;EditText name=new EditText(this);name.setHint("例：お気に入りの絵柄");
        new StudioDialogBuilder(this).setTitle("プロンプト部品を保存").setView(name).setPositiveButton("保存",(d,w)->{
            String n=name.getText().toString().trim();if(n.isEmpty())return;try{
                JSONObject all=new JSONObject(getPreferences(0).getString("promptParts.v1","{}"));all.put(n,obj("prompt",prompt.getText().toString(),"negative",negative.getText().toString()));
                getPreferences(0).edit().putString("promptParts.v1",all.toString()).apply();toast("保存しました");
            }catch(Exception e){toast("保存失敗");}
        }).setNegativeButton("取消",null).show();
    }
    private String combineTags(String a,String b){return a.trim().isEmpty()?b:b.trim().isEmpty()?a:a.trim().replaceAll(",\\s*$","")+", "+b;}
    private void showPromptParts(){
        if(workspaceLocked())return;try{
            JSONObject all=new JSONObject(getPreferences(0).getString("promptParts.v1","{}"));ArrayList<String> names=new ArrayList<>();all.keys().forEachRemaining(names::add);Collections.sort(names);
            if(names.isEmpty()){toast("先にプロンプト部品を保存してください");return;}
            new StudioDialogBuilder(this).setTitle("プロンプト部品").setItems(names.toArray(new String[0]),(d,i)->{
                String name=names.get(i);JSONObject part=all.optJSONObject(name);if(part==null)return;
                new StudioDialogBuilder(this).setTitle(name).setItems(new String[]{"今のプロンプトに追加","置き換える","部品を削除"},(x,j)->{
                    if(j==2){all.remove(name);getPreferences(0).edit().putString("promptParts.v1",all.toString()).apply();return;}
                    prompt.setText(j==0?combineTags(prompt.getText().toString(),part.optString("prompt")):part.optString("prompt"));negative.setText(j==0?combineTags(negative.getText().toString(),part.optString("negative")):part.optString("negative"));
                }).show();
            }).setNegativeButton("閉じる",null).show();
        }catch(Exception e){toast("部品を読み込めません");}
    }
    private void chooseReference(){
        if(imageDraftLocked())return;
        new StudioDialogBuilder(this).setTitle("参照画像").setMessage("SD1.5 / SDXL（Illustrious・Ponyなど）：絵柄・顔参照。FLUX.1-dev / SD3.5 Large：画像参照（実験的、A100推奨）。FLUX.2 Klein：指示ベースの画像参照（強さ調整なし）。その他は未対応の場合があります。").setItems(new String[]{"画像から選ぶ","現在の画像を参照","参照の種類・強さ","参照を解除"},(d,i)->{
            if(i==0){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),REFERENCE_PICK);}catch(Exception e){toast("画像を選べません");}}
            if(i==1){if(!(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)){toast("画像がありません");return;}try{imageRefPath=storeInput(((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap());renderImageControls();showReferenceSettings();}catch(Exception e){toast("保存失敗");}}
            if(i==2)showReferenceSettings();if(i==3){imageRefPath="";renderImageControls();rememberDraft();}
        }).setNegativeButton("取消",null).show();
    }
    private void loadReference(android.net.Uri uri){if(imageDraftLocked())return;catalog.execute(()->{try{BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;try(InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>1536)sample*=2;o.inJustDecodeBounds=false;o.inSampleSize=sample;Bitmap b;try(InputStream in=getContentResolver().openInputStream(uri)){b=BitmapFactory.decodeStream(in,null,o);}String name=storeInput(b);ui(()->{if(!isDestroyed()&&!imageDraftLocked()&&imageMode&&!videoMode){imageRefPath=name;renderImageControls();showReferenceSettings();}});}catch(Exception e){ui(()->toast("参照画像の読み込み失敗"));}});}
    private void showReferenceSettings(){
        if(imageDraftLocked())return;LinearLayout body=column();body.setPadding(dp(16),0,dp(16),dp(8));RadioGroup modes=new RadioGroup(this);RadioButton style=new RadioButton(this),face=new RadioButton(this);style.setText("絵柄・雰囲気を参考にする");face.setText("人物の顔を参考にする");style.setId(View.generateViewId());face.setId(View.generateViewId());modes.addView(style);modes.addView(face);String refModel=model.getText().toString().toLowerCase(Locale.ROOT);boolean flux=refModel.contains("flux")||refModel.contains("stable-diffusion-3")||refModel.contains("sd3.5")||refModel.contains("sd3-");face.setEnabled(!flux);modes.check(!flux&&"face".equals(imageRefType)?face.getId():style.getId());body.addView(modes);if(flux)caption(body,"FLUX.2 Kleinは指示ベースの参照で、強さの指定は適用されません。FLUX.1 / SD3.5は試験的対応です。");TextView amount=caption(body,"参照の強さ "+Math.round(imageRefScale*100)+"%");SeekBar seek=new SeekBar(this);seek.setMax(100);seek.setProgress((int)Math.round(imageRefScale*100));body.addView(seek);seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int n,boolean u){amount.setText("参照の強さ "+n+"%");}});new StudioDialogBuilder(this).setTitle("参照画像の設定").setView(body).setPositiveButton("適用",(d,i)->{imageRefType=modes.getCheckedRadioButtonId()==face.getId()?"face":"style";imageRefScale=seek.getProgress()/100.0;renderImageControls();rememberDraft();}).setNegativeButton("取消",null).show();
    }
    private void manageLoras(){
        if(imageDraftLocked())return;ArrayList<String> choices=new ArrayList<>();for(int i=0;i<imageLoras.length();i++){JSONObject l=imageLoras.optJSONObject(i);if(l!=null)choices.add(shortModel(l.optString("repo"))+" · "+l.optString("weight"));}choices.add("＋ Hugging Faceから追加");new StudioDialogBuilder(this).setTitle("追加モデル（LoRA）").setItems(choices.toArray(new String[0]),(d,i)->{if(i==imageLoras.length()){if(imageLoras.length()>=3){toast("同時に追加できるのは3件までです");return;}editLora(-1);}else editLora(i);}).setNegativeButton("閉じる",null).show();
    }
    private void editLora(int index){
        JSONObject old=index<0?null:imageLoras.optJSONObject(index);LinearLayout body=column();body.setPadding(dp(16),0,dp(16),dp(8));caption(body,"ベースモデルと同じ系統のLoRAを指定してください。");EditText repo=field(body,"Hugging Faceの owner/model",old==null?"":old.optString("repo"));EditText name=field(body,"ファイル名（.safetensors）",old==null?"":old.optString("file"));EditText strength=field(body,"適用の強さ（0〜2）",old==null?"0.7":old.optString("weight","0.7"));strength.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        AlertDialog.Builder b=new StudioDialogBuilder(this).setTitle("追加モデル").setView(body).setPositiveButton("適用",null).setNegativeButton("取消",null);if(index>=0)b.setNeutralButton("解除",(d,i)->{imageLoras.remove(index);renderImageControls();rememberDraft();});AlertDialog dialog=b.create();dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{String r=repo.getText().toString().trim(),file=name.getText().toString().trim();double w=Double.parseDouble(strength.getText().toString());if(!validModel(r)||r.contains("::")||!file.matches("[A-Za-z0-9_.() /-]+\\.safetensors")||file.startsWith("/")||file.contains("..")||!Double.isFinite(w)||w<0||w>2)throw new IOException("モデルID・ファイル名・強さを確認してください");JSONObject value=obj("repo",r,"file",file,"weight",w);if(index<0)imageLoras.put(value);else imageLoras.put(index,value);renderImageControls();rememberDraft();dialog.dismiss();}catch(Exception e){toast(e.getMessage());}});
    }
    private JSONObject characterBook(){try{return new JSONObject(getPreferences(0).getString("characterBook.v1","{}"));}catch(Exception e){return new JSONObject();}}
    private void showCharacterBook(){
        if(imageDraftLocked())return;JSONObject book=characterBook();ArrayList<String> names=new ArrayList<>();book.keys().forEachRemaining(names::add);Collections.sort(names);names.add("＋ 現在の人物・絵柄を登録");new StudioDialogBuilder(this).setTitle("キャラクター・絵柄").setItems(names.toArray(new String[0]),(d,i)->{
            if(i==names.size()-1){LinearLayout body=column();EditText name=field(body,"名前",""),tags=field(body,"外見や絵柄のタグ",prompt.getText().toString());new StudioDialogBuilder(this).setTitle("登録").setView(body).setPositiveButton("保存",(x,y)->{try{String n=name.getText().toString().trim();if(n.isEmpty())return;book.put(n,obj("tags",tags.getText().toString(),"reference",imageRefPath,"referenceType",imageRefType,"referenceScale",imageRefScale,"loras",new JSONArray(imageLoras.toString())));getPreferences(0).edit().putString("characterBook.v1",book.toString()).apply();toast("登録しました");}catch(Exception e){toast("登録失敗");}}).setNegativeButton("取消",null).show();return;}
            String name=names.get(i);JSONObject entry=book.optJSONObject(name);if(entry==null)return;new StudioDialogBuilder(this).setTitle(name).setItems(new String[]{"タグだけ追加","タグ・参照画像・追加モデルを適用","登録を削除"},(x,j)->{if(j==2){book.remove(name);getPreferences(0).edit().putString("characterBook.v1",book.toString()).apply();return;}applyTagText(combineTags(prompt.getText().toString(),entry.optString("tags")));if(j==1){imageRefPath=entry.optString("reference");imageRefType=entry.optString("referenceType","style");imageRefScale=entry.optDouble("referenceScale",0.55);JSONArray l=entry.optJSONArray("loras");imageLoras=l==null?new JSONArray():l;renderImageControls();}rememberDraft();}).show();
        }).setNegativeButton("閉じる",null).show();
    }
    private void chooseImageSource(){
        if(imageDraftLocked())return;
        new StudioDialogBuilder(this).setTitle("元画像を使う").setItems(new String[]{"画像を選択","表示中の画像を使用","元画像を編集","元画像を解除"},(d,i)->{
            if(i==2){openSourceEditor();return;}
            if(i==3){parentWork="";imageSourcePath="";imageMaskPath="";imageEditMode="normal";imageRegionPrompt="";regionUseBase=false;renderImageControls();return;}
            if(i==1){JSONObject selected=readWork(selectedWork);if(isBlind(selected)){toast("ブラインド作品は解除後に使用できます");return;}if(selected==null||!workMedia(selected).isFile()){toast("表示中の画像がありません");return;}Bitmap bmp=BitmapFactory.decodeFile(workMedia(selected).getAbsolutePath());try{imageSourcePath="import".equals(selected.optString("operation"))&&validInput(selected.optString("source"))?selected.optString("source"):storeInput(bmp);imageMaskPath="";imageEditMode="normal";imageRegionPrompt="";regionUseBase=false;parentWork=selectedWork;renderImageControls();}catch(Exception e){toast("元画像保存失敗");}return;}
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),IMAGE_PICK);}catch(Exception e){toast("画像選択を開けません");}
        }).show();
    }
    private Bitmap decodeSmall(File file,int limit){BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getAbsolutePath(),o);int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>limit*2)sample*=2;o.inJustDecodeBounds=false;o.inSampleSize=sample;return BitmapFactory.decodeFile(file.getAbsolutePath(),o);}
    private String storeInput(Bitmap bmp)throws Exception{
        if(bmp==null)throw new IOException("画像がありません");
        float scale=Math.min(1f,(float)IMAGE_MAX_EDGE/Math.max(bmp.getWidth(),bmp.getHeight()));
        Bitmap small=Bitmap.createScaledBitmap(bmp,Math.max(1,Math.round(bmp.getWidth()*scale)),Math.max(1,Math.round(bmp.getHeight()*scale)),true);
        String name="studio-input-"+UUID.randomUUID()+".png";
        try(OutputStream out=new FileOutputStream(new File(getFilesDir(),name))){if(!small.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("入力画像保存失敗");}
        return name;
    }
    private boolean validInput(String name){return name!=null&&name.matches("studio-input-[a-f0-9-]+\\.(png|jpg)")&&new File(getFilesDir(),name).isFile();}
    private byte[] readInput(String name)throws IOException{
        if(!validInput(name))throw new IOException("元画像が見つかりません");File file=new File(getFilesDir(),name);if(file.length()>40L*1024*1024)throw new IOException("元画像が大きすぎます");
        try(InputStream in=new FileInputStream(file);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] bytes=new byte[65536];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);return out.toByteArray();}
    }
    private JSONObject archiveImportedSource(String name)throws Exception{
        File source=new File(getFilesDir(),name);if(!validInput(name))throw new IOException("元画像がありません");
        for(JSONObject item:listWorks())if("import".equals(item.optString("operation"))&&name.equals(item.optString("source"))&&workMedia(item).isFile())return item;
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(source.getAbsolutePath(),o);if(o.outWidth<=0||o.outHeight<=0)throw new IOException("画像形式非対応");
        JSONObject item=obj("id",UUID.randomUUID().toString(),"type","image","operation","import","title","元画像","source",name,"width",o.outWidth,"height",o.outHeight,"created",System.currentTimeMillis(),"completed",System.currentTimeMillis());copyFile(source,workMedia(item));writeWork(item);return item;
    }
    private void openSourceEditor(){if(workspaceLocked()){toast("生成完了後に元画像を編集できます");return;}if(!validInput(imageSourcePath)){chooseImageSource();return;}try{JSONObject item=archiveImportedSource(imageSourcePath);openMode(true);refreshImageHistory(false);showArchiveImage(item);showImageActions();}catch(Exception e){toast("元画像の編集："+e.getMessage());}}
    private void loadImageSource(android.net.Uri uri){
        if(imageDraftLocked())return;catalog.execute(()->{try{
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;try(InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
            int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>IMAGE_MAX_EDGE*2)sample*=2;o.inJustDecodeBounds=false;o.inSampleSize=sample;
            Bitmap bmp;try(InputStream in=getContentResolver().openInputStream(uri)){bmp=BitmapFactory.decodeStream(in,null,o);}String name=storeInput(bmp);JSONObject item=archiveImportedSource(name);
            ui(()->{if(!isDestroyed()&&!imageDraftLocked()&&imageMode&&!videoMode){imageSourcePath=name;imageMaskPath="";imageEditMode="normal";imageRegionPrompt="";regionUseBase=false;parentWork=item.optString("id");renderImageControls();rememberDraft();if(!workspaceLocked()){refreshImageHistory(false);showArchiveImage(item);}toast("元画像を追加しました");}});
        }catch(Exception e){ui(()->toast("元画像の読み込み失敗"));}});
    }
    private void clearImageResults(){if(compactActions!=null)compactActions.setVisibility(View.GONE);if(imageHistoryScroll!=null)imageHistoryScroll.setVisibility(View.GONE);if(imageFavorite!=null){imageFavorite.setVisibility(View.GONE);imageEditButton.setVisibility(View.GONE);imageMore.setVisibility(View.GONE);}imageBatch.clear();selectedWork="";blindCanvas=false;blindCanvasBatch="";if(blindActions!=null)blindActions.setVisibility(View.GONE);if(imageThumbs!=null)imageThumbs.removeAllViews();if(imageSeedInfo!=null){imageSeedInfo.setVisibility(View.GONE);variationButton.setVisibility(View.GONE);restoreImageButton.setVisibility(View.GONE);}}
    private void restoreSelectedWork(){JSONObject work=readWork(selectedWork);if(work!=null)restoreWork(work,false);}
    private void makeVariation(){JSONObject work=readWork(selectedWork);if(work!=null)restoreWork(work,true);}
    private void buildVideo(){
        LinearLayout p=page("video");LinearLayout header=row();header.setGravity(Gravity.CENTER_VERTICAL);p.addView(header);
        TextView title=title(header,"Video Studio",25);title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));Button back=button(header,"種類を変更",v->showPage("gen"));back.setTextSize(12);back.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        LinearLayout mc=card(p,0xfffff4ef);sectionHeading(mc,"モデル・生成方式","video");videoType=button(mc,"文章から動画",v->new StudioDialogBuilder(this).setTitle("動画の作り方").setItems(new String[]{"文章から動画","画像から動画"},(d,i)->{videoFromImage=i==1;renderVideoMode();}).show());
        videoModelButton=button(mc,"",v->chooseVideoModel());setStudioButtonIcon(videoModelButton,"layers");setStudioButtonIcon(videoType,"video");videoHint=caption(mc,"");videoModelSourceButton=button(mc,"取得元：Hugging Face（推奨）",v->chooseModelSource(videoModel));videoModelSourceButton.setTextSize(12);setStudioButtonIcon(videoModelSourceButton,"download");
        videoSourceGroup=column();mc.addView(videoSourceGroup);videoSourcePreview=new ImageView(this);videoSourcePreview.setAdjustViewBounds(true);videoSourcePreview.setMaxHeight(dp(220));videoSourcePreview.setVisibility(View.GONE);videoSourceGroup.addView(videoSourcePreview,new LinearLayout.LayoutParams(-1,-2));
        videoImageButton=button(videoSourceGroup,"開始画像を選択",v->{if(workspaceLocked())return;Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);try{startActivityForResult(pick,VIDEO_PICK);}catch(Exception e){toast("画像選択を開けません");}});
        LinearLayout pc=card(p,BG);sectionHeading(pc,"プロンプト","text");videoPrompt=field(pc,"動き・カメラ・場面を説明","");videoPrompt.setMinLines(4);videoPrompt.setGravity(Gravity.TOP|Gravity.START);studioGap(pc,5);
        LinearLayout settings=card(p,BG);sectionHeading(settings,"サイズ・時間","ratio");LinearLayout params=column();settings.addView(params);LinearLayout dimensions=row();params.addView(dimensions);LinearLayout a=column(),b=column();dimensions.addView(a,new LinearLayout.LayoutParams(0,-2,1));dimensions.addView(b,new LinearLayout.LayoutParams(0,-2,1));videoWidth=numeric(a,"幅","832",false);videoHeight=numeric(b,"高さ","480",false);
        LinearLayout length=row();params.addView(length);LinearLayout l=column(),r=column();length.addView(l,new LinearLayout.LayoutParams(0,-2,1));length.addView(r,new LinearLayout.LayoutParams(0,-2,1));videoFrames=numeric(l,"フレーム数","81",false);videoFps=numeric(r,"FPS","24",false);videoSizeSummary=caption(settings,"");Button preset=button(settings,"品質プリセット　⌄",v->chooseVideoPreset());setStudioButtonIcon(preset,"sliders");android.text.TextWatcher watcher=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence x,int st,int c,int after){}public void onTextChanged(CharSequence x,int st,int before,int c){refreshVideoSummary();}public void afterTextChanged(android.text.Editable e){}};for(EditText f:new EditText[]{videoWidth,videoHeight,videoFrames,videoFps})f.addTextChangedListener(watcher);
        LinearLayout advanced=column();advanced.setVisibility(View.GONE);Button advancedVideo=button(settings,"生成の調整　⌄",v->advanced.setVisibility(advanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));setStudioButtonIcon(advancedVideo,"sliders");settings.addView(advanced);
        videoNegative=field(advanced,"ネガティブプロンプト（任意）","blurry, low quality, distorted anatomy, inconsistent motion, flickering, jitter, compression artifacts, text, watermark");videoSteps=numeric(advanced,"Steps","50",false);videoCfg=numeric(advanced,"CFG","5.0",true);videoSeed=numeric(advanced,"Seed（-1 = Random）","-1",false);
        videoGenerate=button(settings,"動画を生成",v->generateVideo());accent(videoGenerate,VIDEO_ORANGE);setStudioButtonIcon(videoGenerate,"spark");
        LinearLayout result=card(p,BG);sectionHeading(result,"生成結果","video");videoResultInfo=caption(result,"生成した動画がここに表示されます");videoView=new VideoView(this);videoView.setVisibility(View.GONE);result.addView(videoView,new LinearLayout.LayoutParams(-1,dp(230)));
        videoPlay=button(result,"再生 / 一時停止",v->{if(videoFile==null)return;if(videoView.isPlaying())videoView.pause();else videoView.start();});videoPlay.setVisibility(View.GONE);setStudioButtonIcon(videoPlay,"play");
        videoSave=button(result,"MP4を端末に保存",v->saveCurrentVideo());videoSave.setVisibility(View.GONE);setStudioButtonIcon(videoSave,"download");button(p,"実行ログ",v->showLogs());
        if(videoImageOnly(videoModel))videoFromImage=true;applyVideoPreset(1);renderVideoMode();refreshVideoSummary();
        String previous=getPreferences(0).getString("lastVideo","");if(previous.matches("studio-video-[a-f0-9-]+\\.mp4")){File file=new File(getFilesDir(),previous);if(file.isFile())showVideo(file);}
    }
    private void refreshVideoSummary(){if(videoSizeSummary==null)return;try{int w=Integer.parseInt(videoWidth.getText().toString()),h=Integer.parseInt(videoHeight.getText().toString()),f=Integer.parseInt(videoFrames.getText().toString()),fps=Integer.parseInt(videoFps.getText().toString());if(w<1||h<1||f<1||fps<1)throw new IllegalArgumentException();videoSizeSummary.setText(String.format(Locale.US,"%d × %d px  ·  %.1f秒  ·  %d fps",w,h,f/(double)fps,fps));}catch(Exception e){videoSizeSummary.setText("サイズ・時間を入力");}}
    private void renderVideoMode(){
        if(videoModelSourceButton!=null)videoModelSourceButton.setText("取得元："+sourceLabel(videoModel)+"　⌄");
        videoType.setText(videoFromImage?"画像から動画　⌄":"文章から動画　⌄");
        
        videoModelButton.setText(shortModel(videoModel)+"　⌄");
        videoSourceGroup.setVisibility(videoFromImage?View.VISIBLE:View.GONE);
        videoHint.setText((videoImageOnly(videoModel)?"画像→動画専用":videoTextOnly(videoModel)?"文章→動画専用":"モデルに応じた生成方式")+" · "+(videoModel.contains("14B")?"大容量RAM / GPU推奨":"Diffusers対応モデル")+"\n"+(videoImageOnly(videoModel)&&!videoFromImage||videoTextOnly(videoModel)&&videoFromImage?"選択中の生成方式に対応していません":""));
    }
    private void chooseVideoModel(){
        if(workspaceLocked())return;
        ArrayList<String> ids=new ArrayList<>(videoModels());ArrayList<String> labels=new ArrayList<>();for(String id:ids)labels.add(shortModel(id));labels.add("モデルを検索・追加　›");new StudioDialogBuilder(this).setTitle("動画モデル").setItems(labels.toArray(new String[0]),(d,i)->{if(i==ids.size())openVideoLibrary();else useVideoModel(ids.get(i));}).setNegativeButton("取消",null).show();
    }
    private void chooseVideoPreset(){
        if(workspaceLocked())return;
        new StudioDialogBuilder(this).setTitle("品質プリセット").setItems(new String[]{"試作 · 短い動画","標準 · 品質重視","高品質 · 長めの動画"},(d,i)->applyVideoPreset(i)).setNegativeButton("取消",null).show();
    }
    private void applyVideoPreset(int level){
        String n=videoModel.toLowerCase(Locale.ROOT);boolean wan=n.contains("wan"),big=wan&&(n.contains("2.2")||n.contains("14b")),cog=n.contains("cogvideo");
        int w=level==0?512:level==2&&big?1280:cog?720:832;
        int h=level==0?320:level==2&&big?704:480;
        int frames=level==0?33:level==2&&big?121:cog?49:81;
        if(videoFromImage&&videoSource!=null&&videoSource.getHeight()>videoSource.getWidth()){int swap=w;w=h;h=swap;}
        videoWidth.setText(""+w);videoHeight.setText(""+h);videoFrames.setText(""+frames);
        videoFps.setText(cog?"8":wan&&!n.contains("2.2")?"16":"24");videoSteps.setText(level==0?"25":"50");videoCfg.setText(cog?"6.0":"5.0");
    }
    private void setVideoSource(Bitmap original){
        int w=original.getWidth(),h=original.getHeight();float ratio=Math.min(1f,1024f/Math.max(w,h));
        videoSource=Bitmap.createScaledBitmap(original,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)),true);videoSourcePath="";
        videoSourcePreview.setImageBitmap(videoSource);videoSourcePreview.setVisibility(View.VISIBLE);videoImageButton.setText("開始画像を変更");
    }
    private void loadVideoSource(android.net.Uri uri){
        if(workspaceLocked())return;
        catalog.execute(()->{try{
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;try(InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,opts);}
            int sample=1;while(Math.max(opts.outWidth,opts.outHeight)/sample>2048)sample*=2;
            opts.inJustDecodeBounds=false;opts.inSampleSize=sample;
            Bitmap bmp;try(InputStream in=getContentResolver().openInputStream(uri)){bmp=BitmapFactory.decodeStream(in,null,opts);}
            if(bmp==null)throw new IOException("画像形式を読み込めません");
            ui(()->{if(!isDestroyed()&&!workspaceLocked())setVideoSource(bmp);});
        }catch(Exception e){ui(()->toast("画像読み込み失敗: "+e.getMessage()));}});
    }
    private void generateVideo(){
        if(workspaceLocked()||!videoMode)return;
        if(!getPreferences(0).getString(PENDING,"").isEmpty()&&!runtime.isEmpty()){if(token.isEmpty())authorize();else if(!resumePending())toast("前回の生成を確認するかGPUを解放してください");return;}
        if(uncertain){toast("GPUを解放してから再試行してください");showPage("runtime");return;}
        try{
            String p=videoPrompt.getText().toString().trim();if(p.isEmpty())throw new IllegalArgumentException("プロンプトを入力してください");
            int w=Integer.parseInt(videoWidth.getText().toString()),h=Integer.parseInt(videoHeight.getText().toString()),frames=Integer.parseInt(videoFrames.getText().toString()),fps=Integer.parseInt(videoFps.getText().toString()),steps=Integer.parseInt(videoSteps.getText().toString());
            double cfg=Double.parseDouble(videoCfg.getText().toString());long seed=Long.parseLong(videoSeed.getText().toString());
            boolean i2v=videoFromImage;String n=videoModel.toLowerCase(Locale.ROOT);boolean wan=n.contains("wan"),ltx=n.contains("ltx"),cog=n.contains("cogvideo");if(!isVideoModel(videoModel)||i2v&&videoTextOnly(videoModel)||!i2v&&videoImageOnly(videoModel))throw new IllegalArgumentException("モデルと生成方式を確認してください");
            int stride=ltx?8:wan||cog?4:1;int align=cog?16:wan||ltx?32:16;
            int maxSide=1920,maxFrames=257;
            if(w<256||h<256||w>maxSide||h>maxSide||w%align!=0||h%align!=0||frames<9||frames>maxFrames||(frames-1)%stride!=0||fps<8||fps>60||steps<1||steps>100||!Double.isFinite(cfg)||cfg<0||cfg>30||seed< -1)throw new IllegalArgumentException("幅・高さ256〜"+maxSide+"（"+align+"の倍数）、フレーム9〜"+maxFrames+"（"+stride+"n+1）、FPS8〜60、Steps1〜100、CFG0〜30");
            if(i2v&&videoSource==null)throw new IllegalArgumentException("開始画像を選択してください");
            if(seed<0)seed=new java.security.SecureRandom().nextInt()&0x7fffffffL;
            String encoded="";if(i2v){if(!validInput(videoSourcePath))videoSourcePath=storeInput(videoSource);encoded=android.util.Base64.encodeToString(readInput(videoSourcePath),android.util.Base64.NO_WRAP);}
            draftWork=obj("id",UUID.randomUUID().toString(),"type","video","created",System.currentTimeMillis(),"model",videoModel,"prompt",p,"negative",videoNegative.getText().toString(),"width",w,"height",h,"frames",frames,"fps",fps,"steps",steps,"cfg",cfg,"seed",seed,"i2v",i2v,"source",i2v?videoSourcePath:"","parent",parentWork);
            String file="studio-video-"+UUID.randomUUID()+".mp4";
            String head="import torch,gc,base64,io,os\nfrom PIL import Image, ImageOps\nfrom diffusers.utils import export_to_video\nassert torch.cuda.is_available(), 'GPU unavailable'\nmodel_id="+pythonText(videoModel)+"\nif model_id==\'Wan-AI/Wan2.2-TI2V-5B-Diffusers\' and not (torch.cuda.get_device_capability(0)[0]>=8): raise RuntimeError(\'Wan 2.2 5B: A100, G4 or L4 required for this implementation; release T4 and select another GPU.\')\nmode='"+(i2v?"i2v":"t2v")+"'\n";
            String code=head+"def studio_video_tokenizer(repo):\n    import sys, subprocess, tempfile, traceback\n    from transformers import AutoTokenizer\n    print('STUDIO_STAGE:動画用トークナイザーを確認中…',flush=True)\n    try:\n        tokenizer=AutoTokenizer.from_pretrained(repo,subfolder='tokenizer',trust_remote_code=False,token=False)\n        tokenizer('A moving landscape')\n        return tokenizer\n    except Exception as error:\n        detail=traceback.format_exc().lower()\n        if not any(s in detail for s in ('protobuf','gencode','sentencepiece','spiece.model','tiktoken')):\n            raise\n        print('Tokenizer compatibility error: '+str(error),flush=True)\n    print('STUDIO_STAGE:SentencePiece互換環境でトークナイザーを変換中…',flush=True)\n    # Keep the notebook's installed packages and already imported protobuf modules unchanged.\n    with tempfile.TemporaryDirectory(prefix='studio-tokenizer-') as root:\n        deps=os.path.join(root,'deps')\n        output=os.path.join(root,'tokenizer')\n        subprocess.run([sys.executable,'-m','pip','install','--disable-pip-version-check','--no-deps','--only-binary=:all:','--target',deps,'sentencepiece==0.2.1'],check=True,timeout=180)\n        env=os.environ.copy()\n        env['PYTHONPATH']=deps+(os.pathsep+env['PYTHONPATH'] if env.get('PYTHONPATH') else '')\n        script=\"import sys, os, sentencepiece\\nfrom sentencepiece import sentencepiece_model_pb2\\nfrom transformers import AutoTokenizer\\nprint('Isolated SentencePiece:',sentencepiece.__version__,flush=True)\\nt=AutoTokenizer.from_pretrained(sys.argv[1],subfolder='tokenizer',trust_remote_code=False,token=False)\\nt('A moving landscape')\\nt.save_pretrained(sys.argv[2])\\nassert os.path.isfile(os.path.join(sys.argv[2],'tokenizer.json')), 'Fast tokenizer export missing'\"\n        subprocess.run([sys.executable,'-c',script,repo,output],env=env,check=True,timeout=300)\n        tokenizer=AutoTokenizer.from_pretrained(output,local_files_only=True,trust_remote_code=False)\n        tokenizer('A moving landscape')\n    print('Tokenizer compatibility repair successful',flush=True)\n    return tokenizer\n"+"def studio_make_video():\n    global studio_video_key,studio_video_pipe\n    studio_park_models('video')\n    key=('video',model_id,mode,studio_cached_path)\n    if globals().get('studio_video_key')!=key or 'studio_video_pipe' not in globals():\n        globals().pop('studio_video_pipe',None)\n        studio_video_key=None\n        gc.collect(); torch.cuda.empty_cache()\n        print('STUDIO_STAGE:動画モデルをダウンロード・読み込み中…',flush=True)\n        print('GPU: '+torch.cuda.get_device_name(0)+' / '+str(round(torch.cuda.get_device_properties(0).total_memory/1024**3,1))+' GiB',flush=True)\n        dtype=torch.bfloat16 if (torch.cuda.get_device_capability(0)[0]>=8) else torch.float16\n        import diffusers,inspect,json\n        from huggingface_hub import hf_hub_download\n        repo=studio_cached_path or model_id\n        index_path=os.path.join(studio_cached_path,'model_index.json') if studio_cached_path else hf_hub_download(repo_id=model_id,filename='model_index.json',token=False)\n        with open(index_path,encoding='utf-8') as f: index=json.load(f)\n        name=index.get('_class_name','')\n        if not isinstance(name,str): raise ValueError('Invalid video pipeline config')\n        if name=='WanPipeline' and mode=='i2v' and index.get('expand_timesteps',False): name='WanImageToVideoPipeline'\n        if model_id=='Wan-AI/Wan2.2-TI2V-5B-Diffusers': name='WanImageToVideoPipeline' if mode=='i2v' else 'WanPipeline'\n        if name in ('LTXPipeline','LTXImageToVideoPipeline'): name='LTXImageToVideoPipeline' if mode=='i2v' else 'LTXPipeline'\n        cls=getattr(diffusers,name,None)\n        if cls is None or not getattr(cls,'__module__','').startswith('diffusers.pipelines') or not name.endswith('Pipeline'): raise ValueError('Unsupported Diffusers video pipeline: '+name)\n        params=inspect.signature(cls.__call__).parameters\n        if 'prompt' not in params or 'num_frames' not in params or 'width' not in params or 'height' not in params: raise ValueError('Not a supported text/image-to-video pipeline: '+name)\n        if mode=='i2v' and 'image' not in params: raise ValueError('This model does not support image-to-video; choose a compatible model')\n        if mode=='t2v' and 'image' in params and params['image'].default is inspect.Parameter.empty: raise ValueError('This model requires a start image')\n        kwargs=dict(torch_dtype=dtype,use_safetensors=True,token=False)\n        if name in ('WanPipeline','WanImageToVideoPipeline'):\n            from diffusers import AutoencoderKLWan\n            kwargs['vae']=AutoencoderKLWan.from_pretrained(repo,subfolder='vae',torch_dtype=torch.float32,token=False)\n            kwargs['tokenizer']=studio_video_tokenizer(repo)\n            if model_id=='Wan-AI/Wan2.2-TI2V-5B-Diffusers' and mode=='i2v': kwargs.update(image_encoder=None,image_processor=None,expand_timesteps=True)\n        studio_video_pipe=cls.from_pretrained(repo,**kwargs)\n        del kwargs\n        studio_video_pipe.enable_model_cpu_offload()\n        if hasattr(getattr(studio_video_pipe,'vae',None),'enable_tiling'): studio_video_pipe.vae.enable_tiling()\n        if hasattr(getattr(studio_video_pipe,'vae',None),'enable_slicing'): studio_video_pipe.vae.enable_slicing()\n        studio_video_key=key\n        print('モデル読み込み: %.1f秒'%(time.monotonic()-studio_load_start),flush=True)\n    else:\n        print('読み込み済み動画モデルを再利用',flush=True)\n    def progress(pipe,step,timestep,values):\n        print('STUDIO_STAGE:動画生成 '+str(step+1)+'/"+steps+"',flush=True)\n        return values\n    args=dict(prompt="+pythonText(p)+",negative_prompt="+pythonText(videoNegative.getText().toString())+",width="+w+",height="+h+",num_frames="+frames+",num_inference_steps="+steps+",guidance_scale="+cfg+",callback_on_step_end=progress)\n    if mode=='i2v':\n        source=Image.open(io.BytesIO(base64.b64decode("+pythonText(encoded)+"))).convert('RGB')\n        args['image']=ImageOps.fit(source,("+w+","+h+"))\n    import inspect\n    params=inspect.signature(studio_video_pipe.__call__).parameters\n    if 'frame_rate' in params: args['frame_rate']="+fps+"\n    if 'decode_timestep' in params and getattr(getattr(getattr(studio_video_pipe,'vae',None),'config',None),'timestep_conditioning',False):\n        args['decode_timestep']=0.03\n        args['decode_noise_scale']=0.025\n    args={k:v for k,v in args.items() if k in params}\n    if "+seed+">=0: args['generator']=torch.Generator(device='cpu').manual_seed("+seed+")\n    print('STUDIO_STAGE:GPUで動画を生成中…',flush=True)\n    studio_infer_start=time.monotonic()\n    with torch.inference_mode():\n        output=studio_video_pipe(**args)\n        if not hasattr(output,'frames'): raise ValueError('Video pipeline did not return frames')\n        frames=output.frames[0]\n    del output\n    studio_video_pipe.maybe_free_model_hooks()\n    print('動画推論: %.1f秒'%(time.monotonic()-studio_infer_start),flush=True)\n    print('STUDIO_STAGE:MP4に変換中…',flush=True)\n    export_to_video(frames,'"+file+"',fps="+fps+",quality=8)\n    size=os.path.getsize('"+file+"')\n    if size<=0: raise IOError('MP4 export failed')\n    return {'kind':'video','file':'"+file+"','size':size}\nstudio_result=studio_make_video()\n";
            chatPending=false;note("Video: "+videoModel+" | "+w+"x"+h+" "+frames+" frames @ "+fps+"fps | steps="+steps);
            launchGeneration(code);
        }catch(Exception e){toast(String.valueOf(e.getMessage()));}
    }
    private void showVideo(File file){
        videoFile=file;videoView.setVisibility(View.VISIBLE);videoView.setVideoPath(file.getAbsolutePath());videoView.setOnPreparedListener(mp->{mp.setLooping(false);videoView.seekTo(1);});
        videoPlay.setVisibility(View.VISIBLE);videoSave.setVisibility(View.VISIBLE);videoResultInfo.setText("MP4 · "+String.format(Locale.US,"%.1f MB",file.length()/1000000d));
    }
    private void saveCurrentVideo(){File src=videoFile;if(src==null||!src.isFile()){toast("動画ファイルが見つかりません");return;}exportMedia(src,"video",null);}
    private File recoverVideo(long gen,JSONObject conn,JSONObject result)throws Exception{
        String name=result.getString("file");long size=result.getLong("size");
        if(!name.matches("studio-video-[a-f0-9-]+\\.mp4")||size<1||size>250L*1024*1024)throw new IOException("動画ファイル情報が無効です");
        File file=new File(getFilesDir(),name),tmp=new File(getFilesDir(),name+".part");
        if(file.isFile()&&file.length()==size)return file;
        state("生成した動画を受信中…");
        try{
            boolean received=false;
            for(String prefix:new String[]{"/files/","/files/content/"}){
                try(Response response=http.newCall(proxy(conn,prefix+name).build()).execute()){
                    if(!response.isSuccessful()||response.body()==null){if(response.code()==404)continue;throw new IOException("MP4 HTTP "+response.code());}
                    try(InputStream in=response.body().byteStream();OutputStream out=new FileOutputStream(tmp)){
                        byte[] buffer=new byte[65536];long total=0;int n;while((n=in.read(buffer))!=-1){if(!active(gen))throw new IOException("動画受信中断");total+=n;if(total>size)throw new IOException("動画サイズ不一致");out.write(buffer,0,n);}
                    }
                    if(tmp.length()!=size)throw new IOException("動画サイズ不一致");received=true;break;
                }
            }
            if(!received){if(size>24L*1024*1024)throw new IOException("MP4直接取得失敗");JSONObject content;try{content=request(proxy(conn,"/api/contents/"+name+"?type=file&format=base64&content=1"),"GET",null);}catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;content=request(proxy(conn,"/api/contents/content/"+name+"?type=file&format=base64&content=1"),"GET",null);}byte[] bytes=android.util.Base64.decode(content.getString("content"),android.util.Base64.DEFAULT);if(bytes.length!=size)throw new IOException("動画サイズ不一致");try(OutputStream out=new FileOutputStream(tmp)){out.write(bytes);}}
            if(!active(gen)||!tmp.renameTo(file))throw new IOException("動画保存失敗");
            return file;
        }finally{if(tmp.exists())tmp.delete();}
    }
    private void deliverVideo(long gen,File file){ui(()->{if(gen!=generation)return;String old=getPreferences(0).getString("lastVideo","");getPreferences(0).edit().putString("lastVideo",file.getName()).apply();showVideo(file);if(!old.equals(file.getName())&&old.matches("studio-video-[a-f0-9-]+\\.mp4")){new File(getFilesDir(),old).delete();}});}
    // Blind is immutable per generation job, rather than tied to the next-job switch.
    private static boolean isBlind(JSONObject work){return work!=null&&"image".equals(work.optString("type"))&&work.optBoolean("blind",false);}
    private static String blindBatchId(JSONObject work){if(work==null)return "";String id=work.optString("blindBatch",work.optString("id"));if(id.length()>36)id=id.substring(0,36);return id.matches("[a-f0-9-]{36}")?id:"";}
    private String blindJobId(){JSONObject work=activeWork;if(executing&&isBlind(work))return blindBatchId(work);return pendingBlindId;}
    private boolean blindBatchPending(String batch){return !batch.isEmpty()&&batch.equals(blindJobId());}
    private ArrayList<JSONObject> blindBatchItems(String batch){
        ArrayList<JSONObject> items=new ArrayList<>();if(batch==null||!batch.matches("[a-f0-9-]{36}"))return items;
        for(int i=0;i<8;i++){JSONObject entry=readWork(batch+"-"+i);if(entry!=null&&batch.equals(entry.optString("blindBatch"))&&"image".equals(entry.optString("type")))items.add(entry);}return items;
    }
    private View blindTile(){
        FrameLayout frame=new FrameLayout(this);frame.setBackground(round(0xffeee9f7,10,0));frame.setContentDescription("ブラインド生成：画像非表示");StudioIconView lock=new StudioIconView("lock",PURPLE);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(26),dp(26),Gravity.CENTER);frame.addView(lock,lp);return frame;
    }
    private void clearForBlindGeneration(String batch){
        ++imageHistoryRequest;output.setText("");image.setImageDrawable(null);image.setVisibility(View.GONE);hasImage=false;saveImage.setVisibility(View.GONE);animateImage.setVisibility(View.GONE);clearImageResults();blindCanvas=true;blindCanvasBatch=batch;refreshCompactImage();
    }
    private void showBlindCanvas(JSONObject entry){
        if(!isBlind(entry))return;String group=blindBatchId(entry);String current=blindJobId();if(!current.isEmpty()&&!current.equals(group))return;
        ++imageHistoryRequest;output.setText("");image.setImageDrawable(null);image.setVisibility(View.GONE);hasImage=false;saveImage.setVisibility(View.GONE);animateImage.setVisibility(View.GONE);imageSeedInfo.setVisibility(View.GONE);imageFavorite.setVisibility(View.GONE);imageMore.setVisibility(View.GONE);imageEditButton.setVisibility(View.GONE);variationButton.setVisibility(View.GONE);restoreImageButton.setVisibility(View.GONE);
        blindCanvas=true;blindCanvasBatch=group;selectedWork=entry.optString("id");refreshCompactImage();highlightSelectedThumbnail();
    }
    private void refreshBlindControls(){
        if(blindEmptyText==null||blindActions==null)return;boolean pending=blindBatchPending(blindCanvasBatch),saved=blindCanvas&&!selectedWork.isEmpty();
        String label=!blindCanvas?"生成した画像がここに表示されます":pending||workspaceLocked()&&!saved?"ブラインド生成中 · プレビュー非表示":saved?"ブラインド生成 · 画像非表示":"ブラインド生成 · 保存済みの画像はありません";
        blindEmptyText.setText(label);normalEmptyGlyph.setVisibility(blindCanvas?View.GONE:View.VISIBLE);blindEmptyGlyph.setVisibility(blindCanvas?View.VISIBLE:View.GONE);
        blindActions.setVisibility(saved&&!pending?View.VISIBLE:View.GONE);boolean enabled=saved&&!pending&&!blindZipBusy;blindShareButton.setEnabled(enabled);blindRevealButton.setEnabled(enabled);blindDeleteButton.setEnabled(enabled);blindShareButton.setText(blindZipBusy?"ZIP準備中…":"ZIPを共有");
        if(blindCanvas){image.setVisibility(View.GONE);imageEmpty.setVisibility(View.VISIBLE);}
    }
    private void finishBlindUi(String batch){
        if(imageMode&&!videoMode){ArrayList<JSONObject> items=blindBatchItems(batch);if(!items.isEmpty())showBlindCanvas(items.get(0));else{blindCanvas=true;blindCanvasBatch=batch;refreshBlindControls();}refreshImageHistory(false);}
        if("works".equals(currentPage))renderWorks();
    }
    private void showBlindDetail(JSONObject entry){
        if(!isBlind(entry))return;String batch=blindBatchId(entry);ArrayList<JSONObject> items=blindBatchItems(batch);if(items.isEmpty()){toast("作品がありません");return;}boolean pending=blindBatchPending(batch);
        LinearLayout body=column();body.setPadding(dp(18),dp(8),dp(18),dp(12));LinearLayout lockRow=row();lockRow.setGravity(Gravity.CENTER);body.addView(lockRow);lockRow.addView(blindTile(),new LinearLayout.LayoutParams(dp(72),dp(72)));studioGap(body,8);
        TextView label=studioText(body,items.size()+"枚 · "+shortModel(entry.optString("model")),14,INK,true);label.setGravity(Gravity.CENTER);TextView hint=studioText(body,pending?"生成・受信が終わるまでお待ちください。":"画像は表示されません。ZIPには画像と生成条件が入ります。",12,STUDIO_MUTED,false);hint.setGravity(Gravity.CENTER);studioGap(body,8);
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle("ブラインド生成").setView(body).setNegativeButton("閉じる",null).create();
        Button share=button(body,"ZIPを共有",v->{dialog.dismiss();shareBlindBatch(entry);});accent(share,PURPLE);share.setEnabled(!pending&&!blindZipBusy);
        Button reveal=button(body,"自分で見る",v->confirmRevealBlind(entry,dialog));reveal.setEnabled(!pending&&!blindZipBusy);
        Button delete=button(body,"削除",v->confirmDeleteBlind(entry,dialog));delete.setEnabled(!pending&&!blindZipBusy);dialog.show();
    }
    private void confirmRevealBlind(JSONObject entry,AlertDialog previous){
        if(!isBlind(entry))return;String batch=blindBatchId(entry);if(blindZipBusy||blindBatchPending(batch)||workspaceLocked()){toast("生成・共有の完了後に操作してください");return;}
        ArrayList<JSONObject> items=blindBatchItems(batch);if(items.isEmpty()){toast("作品がありません");return;}
        new StudioDialogBuilder(this).setTitle("ブラインドを解除しますか？").setMessage("この生成の"+items.size()+"枚すべてが通常の作品になります。画像とサムネイルが表示されます。").setNegativeButton("取消",null).setPositiveButton("解除して見る",(d,i)->{
            if(blindZipBusy||blindBatchPending(batch)||workspaceLocked())return;
            try{ArrayList<JSONObject> current=blindBatchItems(batch);if(current.isEmpty())throw new IOException("作品がありません");for(JSONObject item:current){item.put("blind",false);writeWork(item);}if(previous!=null)previous.dismiss();JSONObject chosen=current.get(0);if("work".equals(currentPage)&&imageMode){showArchiveImage(chosen);refreshImageHistory(false);}else if("works".equals(currentPage)){renderWorks();showWorkDetail(chosen);}toast("ブラインドを解除しました");}
            catch(Exception e){toast("解除失敗："+e.getMessage());if("works".equals(currentPage))renderWorks();refreshImageHistory(false);}
        }).show();
    }
    private void confirmDeleteBlind(JSONObject entry,AlertDialog previous){
        if(!isBlind(entry))return;String batch=blindBatchId(entry);if(blindZipBusy||blindBatchPending(batch)){toast("生成・共有の完了後に操作してください");return;}
        ArrayList<JSONObject> items=blindBatchItems(batch);if(items.isEmpty())return;
        new StudioDialogBuilder(this).setTitle("ブラインド作品を削除しますか？").setMessage("この生成の"+items.size()+"枚を端末の作品ライブラリから削除します。共有先に送信済みのZIPは削除されません。").setNegativeButton("取消",null).setPositiveButton("削除",(d,i)->{
            if(blindZipBusy||blindBatchPending(batch))return;boolean failed=false;
            for(JSONObject item:blindBatchItems(batch)){File file=workMedia(item);if(file!=null&&file.exists()&&!file.delete()){failed=true;continue;}File meta=workMeta(item.optString("id"));if(meta.exists()&&!meta.delete())failed=true;thumbCache.remove(item.optString("id"));}
            File dir=new File(getCacheDir(),"blind-share");File[] zips=dir.listFiles((f,n)->n.startsWith("blind-"+batch+"-"));if(zips!=null)for(File zip:zips)zip.delete();if(previous!=null)previous.dismiss();
            if(blindCanvas&&batch.equals(blindCanvasBatch)){image.setImageDrawable(null);image.setVisibility(View.GONE);hasImage=false;clearImageResults();refreshCompactImage();}
            refreshImageHistory(false);if("works".equals(currentPage))renderWorks();toast(failed?"一部のファイルを削除できませんでした":"削除しました");
        }).show();
    }
    private void shareBlindBatch(JSONObject entry){
        if(!isBlind(entry))return;String batch=blindBatchId(entry);if(blindZipBusy){toast("ZIPを準備中です");return;}if(blindBatchPending(batch)){toast("生成・受信が終わってから共有できます");return;}if(batch.isEmpty())return;
        blindZipBusy=true;refreshBlindControls();toast("ZIPを準備中…");
        exportWorker.execute(()->{File temp=null,zip=null;try{
            ArrayList<JSONObject> items=blindBatchItems(batch);if(items.isEmpty())throw new IOException("画像がありません");File dir=new File(getCacheDir(),"blind-share");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("共有用フォルダを作成できません");
            File[] old=dir.listFiles();if(old!=null){long cutoff=System.currentTimeMillis()-TimeUnit.DAYS.toMillis(7);for(File file:old)if(file.lastModified()<cutoff&&file.getName().startsWith("blind-"))file.delete();}
            zip=new File(dir,"blind-"+batch+"-"+UUID.randomUUID()+".zip");temp=new File(dir,zip.getName()+".part");
            JSONArray seeds=new JSONArray(),exactSeeds=new JSONArray(),images=new JSONArray();JSONObject first=items.get(0);java.text.SimpleDateFormat time=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",Locale.US);time.setTimeZone(TimeZone.getTimeZone("UTC"));
            JSONObject metadata=obj("prompt",first.optString("prompt"),"negative_prompt",first.optString("negative"),"prompt_template",first.optString("promptTemplate",first.optString("rawPrompt",first.optString("prompt"))),"negative_prompt_template",first.optString("rawNegative",first.optString("negative")),"model",first.optString("model"),"width",first.optInt("width"),"height",first.optInt("height"),"steps",first.optInt("steps"),"cfg",first.optDouble("cfg",0),"sampler",first.optString("actualSampler",first.optString("sampler")),"sampler_requested",first.optString("sampler"),"created_at",time.format(new Date(first.optLong("created"))),"requested_count",first.optInt("blindRequestedCount",items.size()),"count",items.size(),"loras",first.optJSONArray("loras")==null?new JSONArray():first.optJSONArray("loras"),"seeds",seeds,"seeds_exact",exactSeeds,"images",images);
            try(java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(new BufferedOutputStream(new FileOutputStream(temp)))){out.setLevel(java.util.zip.Deflater.NO_COMPRESSION);byte[] buffer=new byte[65536];for(int i=0;i<items.size();i++){JSONObject item=items.get(i);File media=workMedia(item);if(media==null||!media.isFile())throw new IOException("画像ファイルが見つかりません");String filename=String.format(Locale.US,"image_%02d.png",i+1);long actualSeed=item.optLong("seed",-1);seeds.put(actualSeed);exactSeeds.put(Long.toString(actualSeed));images.put(obj("file",filename,"seed",actualSeed,"seed_exact",Long.toString(actualSeed),"prompt",item.optString("prompt"),"negative_prompt",item.optString("negative"),"sampler",item.optString("actualSampler",item.optString("sampler"))));out.putNextEntry(new java.util.zip.ZipEntry(filename));try(InputStream input=new BufferedInputStream(new FileInputStream(media))){int n;while((n=input.read(buffer))!=-1)out.write(buffer,0,n);}out.closeEntry();}
                out.putNextEntry(new java.util.zip.ZipEntry("generation.json"));out.write(metadata.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();}
            if(!temp.renameTo(zip))throw new IOException("ZIP保存失敗");final File shared=zip;
            ui(()->{blindZipBusy=false;refreshBlindControls();if(isDestroyed())return;try{android.net.Uri uri=new android.net.Uri.Builder().scheme("content").authority(getPackageName()+".blindshare").appendPath(shared.getName()).build();Intent send=new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);send.setClipData(ClipData.newRawUri("Colab Studio ZIP",uri));Intent chooser=Intent.createChooser(send,"ブラインド生成を共有").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(chooser);}catch(Exception e){toast("共有できません："+e.getMessage());}});
        }catch(Exception e){if(temp!=null)temp.delete();if(zip!=null)zip.delete();ui(()->{blindZipBusy=false;refreshBlindControls();if(!isDestroyed())toast("ZIP作成失敗："+e.getMessage());});}});
    }
    private File worksDir(){File dir=new File(getFilesDir(),"works");dir.mkdirs();return dir;}
    private File workMeta(String id){return new File(worksDir(),id+".json");}
    private boolean validWorkId(String id){return id!=null&&id.matches("[a-f0-9-]{36}(-[0-9]{1,2})?");}
    private JSONObject readWork(String id){
        if(!validWorkId(id))return null;File file=workMeta(id);if(!file.isFile()||file.length()>2*1024*1024)return null;
        try(InputStream in=new FileInputStream(file);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);return new JSONObject(out.toString("UTF-8"));}catch(Exception e){return null;}
    }
    private synchronized void writeWork(JSONObject entry)throws Exception{
        String id=entry.getString("id");if(!validWorkId(id))throw new IOException("Invalid work ID");File temp=new File(worksDir(),id+".json.part");
        try(OutputStream out=new FileOutputStream(temp)){out.write(entry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        if(!temp.renameTo(workMeta(id)))throw new IOException("作品情報保存失敗");
    }
    private JSONObject workEntry(String kind,int index)throws Exception{
        JSONObject meta=activeWork;if(meta==null)meta=obj("id",UUID.randomUUID().toString(),"type",kind,"model","","prompt","","created",System.currentTimeMillis());
        JSONObject out=new JSONObject(meta.toString());String id=out.getString("id")+"-"+index;out.put("id",id);out.put("type",kind);out.put("gpu",activeGpu);out.put("completed",System.currentTimeMillis());return out;
    }
    private File workMedia(JSONObject entry){
        String id=entry.optString("id"),kind=entry.optString("type");
        if(!validWorkId(id))return null;return new File(worksDir(),id+("image".equals(kind)?".png":".mp4"));
    }
    private void copyFile(File source,File target)throws IOException{
        File temp=new File(target.getParentFile(),target.getName()+".part");
        try(InputStream in=new FileInputStream(source);OutputStream out=new FileOutputStream(temp)){byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);}
        if(temp.length()!=source.length()||!temp.renameTo(target))throw new IOException("作品ファイル保存失敗");
    }
    private JSONObject archiveText(String value)throws Exception{
        JSONObject entry=workEntry("text",0);entry.put("result",value);writeWork(entry);return entry;
    }
    private JSONObject archiveVideo(File file)throws Exception{
        JSONObject entry=workEntry("video",0);copyFile(file,workMedia(entry));writeWork(entry);return entry;
    }
    private synchronized JSONObject archiveImage(long gen,byte[] bytes,long actualSeed,int index,String actualSampler,String revision)throws Exception{
        if(!active(gen))throw new IOException("画像受信中断");JSONObject entry=workEntry("image",index);if(isBlind(entry)){entry.put("blindBatch",activeWork.optString("id"));entry.put("blindIndex",index);entry.put("blindRequestedCount",entry.optInt("count",1));entry.put("promptTemplate",entry.optString("prompt"));}entry.put("seed",actualSeed);JSONArray variants=entry.optJSONArray("promptVariants");if(variants!=null){JSONObject chosen=variants.optJSONObject(index);if(chosen!=null){entry.put("prompt",chosen.getString("prompt"));entry.put("negative",chosen.getString("negative"));}entry.remove("promptVariants");}entry.put("actualSampler",actualSampler);entry.put("revision",revision);entry.put("count",1);
        File dst=workMedia(entry),temp=new File(dst.getParentFile(),dst.getName()+".part");try(OutputStream out=new FileOutputStream(temp)){out.write(bytes);}if(!temp.renameTo(dst))throw new IOException("画像保存失敗");writeWork(entry);return entry;
    }
    private ArrayList<JSONObject> listWorks(){
        ArrayList<JSONObject> items=new ArrayList<>();File[] files=worksDir().listFiles((dir,n)->n.endsWith(".json"));if(files!=null)for(File file:files){JSONObject item=readWork(file.getName().substring(0,file.getName().length()-5));if(item!=null)items.add(item);}
        items.sort((a,b)->Long.compare(b.optLong("completed",0),a.optLong("completed",0)));return items;
    }
    private void buildWorks(){
        LinearLayout p=page("works");pageHeading(p,"作品ライブラリ","生成画像・元画像・動画・文章","image");LinearLayout tools=card(p,BG);Button importImage=button(tools,"＋ 元画像を追加",v->{if(workspaceLocked()){toast("処理完了後に操作してください");return;}openMode(true);try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),IMAGE_PICK);}catch(Exception e){toast("画像選択を開けません");}});accent(importImage,tintFor(tools));
        LinearLayout filters=row();tools.addView(filters);worksFilterButton=button(filters,"すべて　⌄",v->new StudioDialogBuilder(this).setTitle("作品の種類").setItems(new String[]{"すべて","文章","画像","動画"},(d,i)->{worksFilter=i;worksPageIndex=0;renderWorks();}).show());worksFilterButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        worksFavoriteButton=button(filters,"すべて",v->{worksFavorites=!worksFavorites;worksPageIndex=0;renderWorks();});worksFavoriteButton.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));setStudioButtonIcon(worksFavoriteButton,"spark");setStudioButtonIcon(worksFilterButton,"layers");setStudioButtonIcon(importImage,"plus");
        worksSearch=field(tools,"名前・フォルダ・プロンプト・モデルで検索","");Button searchWorks=button(tools,"検索・更新",v->{worksPageIndex=0;renderWorks();});setStudioButtonIcon(searchWorks,"search");worksRows=column();p.addView(worksRows);
    }
    private String workTitle(JSONObject entry){if(isBlind(entry))return "ブラインド生成";String name=entry.optString("title","");if(!name.isEmpty())return name;String p=entry.optString("prompt","").replace('\n',' ').trim();return p.isEmpty()?"生成作品":p.substring(0,Math.min(55,p.length()));}
    private int worksRequest=0,worksPageIndex=0;
    private void renderWorks(){
        if(worksRows==null)return;int request=++worksRequest;worksRows.removeAllViews();String[] filters={"","text","image","video"};worksFilterButton.setText(new String[]{"すべて","文章","画像","動画"}[worksFilter]+"　⌄");worksFavoriteButton.setText(worksFavorites?"★ お気に入り":"すべて");
        String q=worksSearch.getText().toString().trim().toLowerCase(Locale.US);int filter=worksFilter;boolean favorites=worksFavorites;int requestedPage=worksPageIndex;
        previewWorker.execute(()->{ArrayList<JSONObject> entries=new ArrayList<>();HashSet<String> seenBlind=new HashSet<>();for(JSONObject entry:listWorks()){String kind=entry.optString("type");if(filter!=0&&!filters[filter].equals(kind)||favorites&&!entry.optBoolean("favorite"))continue;if(!q.isEmpty()&&!(workTitle(entry)+" "+entry.optString("folder")+" "+entry.optString("prompt")+" "+entry.optString("model")).toLowerCase(Locale.US).contains(q))continue;if(isBlind(entry)&&!seenBlind.add(blindBatchId(entry)))continue;entries.add(entry);if(entries.size()>=WORK_HISTORY_LIMIT)break;}
            ui(()->{if(isDestroyed()||request!=worksRequest||!"works".equals(currentPage))return;if(entries.isEmpty()){worksPageIndex=0;caption(worksRows,"作品はまだありません。生成が成功すると自動保存されます。");return;}int pageCount=(entries.size()+WORK_PAGE_SIZE-1)/WORK_PAGE_SIZE;worksPageIndex=Math.max(0,Math.min(requestedPage,pageCount-1));int start=worksPageIndex*WORK_PAGE_SIZE,end=Math.min(start+WORK_PAGE_SIZE,entries.size());renderWorkPager(start,end,entries.size(),pageCount);renderWorkChunk(entries,start,end,request,pageCount);});
        });
    }
    private void renderWorkPager(int start,int end,int total,int pagesCount){
        LinearLayout line=row();line.setGravity(Gravity.CENTER_VERTICAL);worksRows.addView(line);Button prev=button(line,"‹ 前へ",v->{worksPageIndex--;renderWorks();scrollWorksToTop();});prev.setLayoutParams(new LinearLayout.LayoutParams(0,dp(42),1));prev.setEnabled(worksPageIndex>0);TextView count=studioText(line,(start+1)+"–"+end+" / "+total+"件",12,STUDIO_MUTED,true);count.setGravity(Gravity.CENTER);count.setLayoutParams(new LinearLayout.LayoutParams(0,dp(42),1.25f));Button next=button(line,"次へ ›",v->{worksPageIndex++;renderWorks();scrollWorksToTop();});next.setLayoutParams(new LinearLayout.LayoutParams(0,dp(42),1));next.setEnabled(worksPageIndex+1<pagesCount);
    }
    private void scrollWorksToTop(){View page=pages.get("works");if(page instanceof ScrollView)page.post(()->((ScrollView)page).scrollTo(0,0));}
    private void renderWorkChunk(ArrayList<JSONObject> entries,int from,int end,int request,int pageCount){if(isDestroyed()||request!=worksRequest||!"works".equals(currentPage))return;int count=from;for(int j=from;j<Math.min(from+8,end);j++){JSONObject entry=entries.get(j);
            String kind=entry.optString("type");boolean blind=isBlind(entry);
            LinearLayout card=card(worksRows,BG);LinearLayout r=row();card.addView(r);r.setGravity(Gravity.CENTER_VERTICAL);File media=workMedia(entry);
            if(blind){View lock=blindTile();r.addView(lock,new LinearLayout.LayoutParams(dp(86),dp(86)));}
            else if("image".equals(kind)&&media!=null&&media.isFile()){ImageView thumb=new ImageView(this);thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);previewWorker.execute(()->{Bitmap bmp=cachedThumb(entry);ui(()->{if(!isDestroyed()&&request==worksRequest&&thumb.getParent()!=null)thumb.setImageBitmap(bmp);});});thumb.setBackground(round(softTint(tintFor(worksRows)),12,0));thumb.setClipToOutline(true);r.addView(thumb,new LinearLayout.LayoutParams(dp(86),dp(86)));}
            else{TextView mark=title(r,"video".equals(kind)?"▶":"Aa",22);mark.setTextColor("video".equals(kind)?VIDEO_ORANGE:GREEN);mark.setGravity(Gravity.CENTER);mark.setLayoutParams(new LinearLayout.LayoutParams(dp(65),dp(70)));}
            LinearLayout details=column();details.setPadding(dp(10),0,0,0);r.addView(details,new LinearLayout.LayoutParams(0,-2,1));title(details,(entry.optBoolean("favorite")&&!blind?"★ ":"")+workTitle(entry),15);
            if(blind){studioText(details,"プレビュー非表示 · "+blindBatchItems(blindBatchId(entry)).size()+"枚",12,PURPLE,true);}
            else studioText(details,"import".equals(entry.optString("operation"))?"元画像":("image".equals(kind)?"画像":"video".equals(kind)?"動画":"文章"),12,"image".equals(kind)?PURPLE:"video".equals(kind)?VIDEO_ORANGE:GREEN,true);
            caption(details,("import".equals(entry.optString("operation"))?entry.optString("width")+" × "+entry.optString("height"):shortModel(entry.optString("model")))+" · "+new java.text.SimpleDateFormat("MM/dd HH:mm",Locale.US).format(new Date(entry.optLong("created",0))));if(!blind&&!entry.optString("folder").isEmpty())caption(details,entry.optString("folder"));
            studioGap(card,8);LinearLayout actions=row();card.addView(actions);Button detail=button(actions,blind?"開く":"詳細",v->showWorkDetail(entry));detail.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            if(blind){Button share=button(actions,"ZIPを共有",v->shareBlindBatch(entry));share.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));enabled(share,!blindBatchPending(blindBatchId(entry)));accent(share,tintFor(actions));}
            else{if("text".equals(kind)||(media!=null&&media.isFile())){Button download=button(actions,"保存",v->exportWork(entry));setStudioButtonIcon(download,"download");download.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));}if("image".equals(kind)){Button edit=button(actions,"編集　›",v->{if(workspaceLocked()){toast("処理完了後に操作してください");return;}openMode(true);showArchiveImage(entry);showImageActions();});edit.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));accent(edit,tintFor(actions));}}
            spaceRowChildren(actions);count++;
        }
        if(count<end){final int next=count;clock.postDelayed(()->renderWorkChunk(entries,next,end,request,pageCount),16);}
        else if(end>WORK_PAGE_SIZE||pageCount>1)renderWorkPager(worksPageIndex*WORK_PAGE_SIZE,end,entries.size(),pageCount);
    }
    private void showWorkDetail(JSONObject entry){
        if(isBlind(entry)){showBlindDetail(entry);return;}
        LinearLayout body=column();body.setPadding(dp(16),dp(8),dp(16),dp(8));ScrollView sc=new ScrollView(this);sc.addView(body);
        String kind=entry.optString("type");File media=workMedia(entry);if("image".equals(kind)&&media!=null&&media.isFile()){ImageView thumb=new ImageView(this);thumb.setAdjustViewBounds(true);thumb.setImageBitmap(decodeSmall(media,640));body.addView(thumb,new LinearLayout.LayoutParams(-1,-2));}
        if("text".equals(kind)){TextView result=label(body,entry.optString("result"),15);result.setTextIsSelectable(true);}
        title(body,"import".equals(entry.optString("operation"))?"元画像の情報":"生成条件",17);caption(body,entry.optString("model"));TextView details=label(body,entry.optString("prompt")+"\n\n"+(entry.has("negative")?"Negative: "+entry.optString("negative")+"\n":"")+(entry.has("width")?entry.optString("width")+" × "+entry.optString("height")+" · Steps "+entry.optString("steps")+" · CFG "+entry.optString("cfg")+"\n":"")+(entry.has("seed")?"Seed "+entry.optString("seed")+" · "+entry.optString("sampler",entry.optString("actualSampler"))+"\n":"")+(entry.has("frames")?entry.optString("frames")+" frames / "+entry.optString("fps")+" fps\n":"")+"GPU "+entry.optString("gpu")+(entry.optString("parent").isEmpty()?"":"\n派生元: "+entry.optString("parent")),14);details.setTextIsSelectable(true);
        if(!entry.optString("revision").isEmpty())caption(body,"モデル revision: "+entry.optString("revision"));if(entry.optJSONArray("loras")!=null&&entry.optJSONArray("loras").length()>0)caption(body,"追加モデル: "+entry.optJSONArray("loras").length()+"件");if(!entry.optString("reference").isEmpty())caption(body,"参照画像: "+entry.optString("referenceType")+" · "+Math.round(entry.optDouble("referenceScale",0.55)*100)+"%");
        JSONObject composition=entry.optJSONObject("components");if(composition!=null&&composition.length()>0)caption(body,"モデル構成: "+composition.toString());
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle(workTitle(entry)).setView(sc).setPositiveButton("閉じる",null).create();
        if("text".equals(kind)||(media!=null&&media.isFile())){Button download=button(body,"端末に保存 · "+("text".equals(kind)?"TXT":"video".equals(kind)?"MP4":"PNG"),v->exportWork(entry));setStudioButtonIcon(download,"download");primary(download);}
        Button clone=button(body,"import".equals(entry.optString("operation"))?"元画像を開く":"生成条件を複製して編集",v->{if(workspaceLocked()){toast("処理完了後に操作してください");return;}dialog.dismiss();restoreWork(entry,false);});primary(clone);enabled(clone,!workspaceLocked());
        if("image".equals(kind))button(body,"元画像から派生を作る",v->{if(workspaceLocked()){toast("生成完了後に編集できます");return;}dialog.dismiss();restoreWork(entry,true);});
        if("video".equals(kind)&&media!=null&&media.isFile())button(body,"動画を再生",v->{VideoView player=new VideoView(this);player.setVideoPath(media.getAbsolutePath());player.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(300)));AlertDialog preview=new StudioDialogBuilder(this).setTitle(workTitle(entry)).setView(player).setPositiveButton("閉じる",null).create();preview.setOnDismissListener(x->player.stopPlayback());preview.show();player.setOnPreparedListener(mp->player.start());});
        if("image".equals(kind)&&media!=null&&media.isFile())button(body,"画像を拡大表示",v->{ImageView full=new ImageView(this);full.setAdjustViewBounds(true);full.setImageBitmap(decodeSmall(media,1536));new StudioDialogBuilder(this).setView(full).setPositiveButton("閉じる",null).show();});
        button(body,entry.optBoolean("favorite")?"お気に入りを解除":"★ お気に入りに追加",v->{try{entry.put("favorite",!entry.optBoolean("favorite"));writeWork(entry);dialog.dismiss();renderWorks();}catch(Exception e){toast("更新失敗");}});
        button(body,"名前・フォルダを編集",v->{dialog.dismiss();editWorkName(entry);});
        String parent=entry.optString("parent");if(readWork(parent)!=null)button(body,"派生元を開く",v->{dialog.dismiss();JSONObject original=readWork(parent);if(original!=null)showWorkDetail(original);});
        button(body,"作品を削除",v->new StudioDialogBuilder(this).setTitle("作品を削除しますか？").setMessage("端末に書き出した画像・動画は削除しません。").setNegativeButton("取消",null).setPositiveButton("削除",(d,w)->{File file=workMedia(entry);if(file!=null)file.delete();workMeta(entry.optString("id")).delete();dialog.dismiss();renderWorks();}).show());
        dialog.show();
    }
    private void editWorkName(JSONObject entry){
        LinearLayout body=column();body.setPadding(dp(16),dp(8),dp(16),dp(8));EditText name=field(body,"作品名",entry.optString("title"));EditText folder=field(body,"フォルダ名",entry.optString("folder"));
        new StudioDialogBuilder(this).setTitle("作品を整理").setView(body).setPositiveButton("保存",(d,w)->{try{entry.put("title",name.getText().toString().trim());entry.put("folder",folder.getText().toString().trim());writeWork(entry);renderWorks();}catch(Exception e){toast("保存失敗");}}).setNegativeButton("取消",null).show();
    }
    private void restoreWork(JSONObject entry,boolean variation){
        if(isBlind(entry)){showBlindDetail(entry);return;}if(workspaceLocked())return;if("import".equals(entry.optString("operation"))){try{openMode(true);if(variation){imageSourcePath=storeInput(BitmapFactory.decodeFile(workMedia(entry).getAbsolutePath()));imageMaskPath="";imageEditMode="normal";imageRegionPrompt="";regionUseBase=false;int w=entry.optInt("width",1024),h=entry.optInt("height",1024);width.setText(""+Math.max(256,Math.min(IMAGE_MAX_EDGE,Math.round(w/8f)*8)));height.setText(""+Math.max(256,Math.min(IMAGE_MAX_EDGE,Math.round(h/8f)*8)));imageStrength.setText("0.35");seed.setText("-1");parentWork=entry.optString("id");renderImageControls();rememberDraft();}else showArchiveImage(entry);}catch(Exception e){toast("元画像の読み込み："+e.getMessage());}return;}if("upscale".equals(entry.optString("operation"))||"resize".equals(entry.optString("operation"))){JSONObject original=readWork(entry.optString("parent"));if(original!=null){chooseUpscale(original);return;}toast("元の画像が見つかりません");return;}String kind=entry.optString("type"),id=entry.optString("model");if(!validModel(id)){toast("モデル情報がありません");return;}
        try{
            if("video".equals(kind)){
                if(!isVideoModel(id))throw new IOException("動画モデル非対応");String src=entry.optString("source");if(entry.optBoolean("i2v")&&!validInput(src))throw new IOException("開始画像が見つかりません");
                openVideo();videoModel=id;videoFromImage=entry.optBoolean("i2v");videoSourcePath=src;videoSource=validInput(src)?BitmapFactory.decodeFile(new File(getFilesDir(),src).getAbsolutePath()):null;videoSourcePreview.setImageBitmap(videoSource);videoSourcePreview.setVisibility(videoSource==null?View.GONE:View.VISIBLE);videoImageButton.setText(videoSource==null?"開始画像を選択":"開始画像を変更");
                videoPrompt.setText(entry.optString("prompt"));videoNegative.setText(entry.optString("negative"));videoWidth.setText(entry.optString("width","832"));videoHeight.setText(entry.optString("height","480"));videoFrames.setText(entry.optString("frames","81"));videoFps.setText(entry.optString("fps","24"));videoSteps.setText(entry.optString("steps","50"));videoCfg.setText(entry.optString("cfg","5"));videoSeed.setText(entry.optString("seed","-1"));renderVideoMode();
            }else if("image".equals(kind)){
                String src=entry.optString("source");if(!src.isEmpty()&&!validInput(src))throw new IOException("元画像が見つかりません");
                if(variation){File media=workMedia(entry);Bitmap bmp=media==null?null:BitmapFactory.decodeFile(media.getAbsolutePath());src=storeInput(bmp);}
                openMode(true);selectModel(id);prompt.setText(entry.optString("rawPrompt",entry.optString("prompt")));restorePromptBlocks(entry.optJSONArray("promptBlocks"));negative.setText(entry.optString("rawNegative",entry.optString("negative")));tagMode=entry.optBoolean("tagMode",tagMode);width.setText(entry.optString("width","1024"));height.setText(entry.optString("height","1024"));steps.setText(entry.optString("steps","30"));cfg.setText(entry.optString("cfg","6"));seed.setText(variation?"-1":entry.optString("seed","-1"));imageSampler=entry.optString("sampler","Default");imageCount=1;imageSourcePath=src;imageMaskPath=variation?"":entry.optString("mask");imageEditMode=variation?"normal":entry.optString("editMode","normal");imageRegionPrompt=variation?"":entry.optString("regionPrompt");regionUseBase=!variation&&entry.optBoolean("regionUseBase");qualityTags=entry.optBoolean("qualityTags",false);imageRefPath=entry.optString("reference");imageRefType=entry.optString("referenceType","style");imageRefScale=entry.optDouble("referenceScale",0.55);JSONArray l=entry.optJSONArray("loras");imageLoras=l==null?new JSONArray():l;imageComponents=cleanComponentChoices(entry.optJSONObject("components"));imageStrength.setText(variation?"0.35":entry.optString("strength","0.45"));renderTags();renderImageControls();rememberDraft();
            }else{
                openMode(false);selectModel(id);conversationReset();chatModel=id;chatSystem=entry.optString("system");systemPrompt.setText(chatSystem);prompt.setText(entry.optString("prompt"));temp.setText(entry.optString("temperature","0.7"));tokens.setText(entry.optString("tokens","512"));JSONArray old=entry.optJSONArray("messages");if(old!=null)for(int i=0;i<old.length()-1;i++){JSONObject m=old.optJSONObject(i);if(m!=null&&!"system".equals(m.optString("role")))conversation.put(m);}
                StringBuilder display=new StringBuilder();for(int i=0;i<conversation.length();i++){JSONObject m=conversation.optJSONObject(i);if(m!=null)display.append("user".equals(m.optString("role"))?"あなた\n":"AI\n").append(m.optString("content")).append("\n\n");}chatHistory.setText(display.toString());chatHistory.setVisibility(display.length()==0?View.GONE:View.VISIBLE);output.setText("");
            }
            parentWork=entry.optString("id");toast("生成条件を復元しました。生成ボタンで実行できます。");
        }catch(Exception e){toast("復元失敗："+e.getMessage());}
    }
    private void showArchiveImage(JSONObject item){
        if(isBlind(item)){showBlindCanvas(item);return;}if(!blindJobId().isEmpty())return;
        File media=workMedia(item);Bitmap bmp=media==null?null:decodeSmall(media,1536);if(bmp==null){toast("画像が見つかりません");return;}blindCanvas=false;blindCanvasBatch="";
        selectedWork=item.optString("id");output.setText("");image.setImageBitmap(bmp);image.setVisibility(View.VISIBLE);hasImage=true;saveImage.setVisibility(View.VISIBLE);animateImage.setVisibility(View.VISIBLE);variationButton.setVisibility(View.VISIBLE);restoreImageButton.setVisibility("import".equals(item.optString("operation"))?View.GONE:View.VISIBLE);imageEmpty.setVisibility(View.GONE);imageFavorite.setVisibility(View.VISIBLE);imageEditButton.setVisibility(View.VISIBLE);imageMore.setVisibility(View.VISIBLE);imageFavorite.setText(item.optBoolean("favorite")?"★":"☆");imageSeedInfo.setText(item.optString("width")+" × "+item.optString("height")+("import".equals(item.optString("operation"))?" · 元画像":" · シード "+item.optString("seed")));imageSeedInfo.setVisibility(View.VISIBLE);refreshCompactImage();highlightSelectedThumbnail();
    }
    private Bitmap cachedThumb(JSONObject item){if(isBlind(item))return null;String id=item.optString("id");Bitmap bmp=thumbCache.get(id);if(bmp==null){File f=workMedia(item);if(f!=null&&f.isFile()){bmp=decodeSmall(f,120);if(bmp!=null)thumbCache.put(id,bmp);}}return bmp;}
    private void highlightSelectedThumbnail(){if(imageThumbs==null)return;for(int i=0;i<imageThumbs.getChildCount();i++){View v=imageThumbs.getChildAt(i);boolean selected=(blindCanvas?blindCanvasBatch:selectedWork).equals(v.getTag());v.setAlpha(selected?1f:0.78f);v.setBackground(round(selected?PURPLE:0xffeae5f3,7,0));v.setPadding(dp(selected?2:0),dp(selected?2:0),dp(selected?2:0),dp(selected?2:0));}}
    private int imageHistoryRequest=0;
    private final ExecutorService previewWorker=Executors.newSingleThreadExecutor();
    private void refreshImageHistory(boolean chooseFirst){
        if(imageThumbs==null||!imageMode)return;int request=++imageHistoryRequest;
        if(!blindJobId().isEmpty()){if(!blindCanvas||!blindJobId().equals(blindCanvasBatch))clearForBlindGeneration(blindJobId());imageThumbs.removeAllViews();imageHistoryScroll.setVisibility(View.GONE);return;}
        previewWorker.execute(()->{ArrayList<JSONObject> items=new ArrayList<>();ArrayList<Bitmap> bitmaps=new ArrayList<>();HashSet<String> seenBlind=new HashSet<>();for(JSONObject item:listWorks()){if(!"image".equals(item.optString("type")))continue;boolean blind=isBlind(item);if(blind&&!seenBlind.add(blindBatchId(item)))continue;Bitmap bmp=blind?null:cachedThumb(item);if(!blind&&bmp==null)continue;items.add(item);bitmaps.add(bmp);if(items.size()>=18)break;}
            ui(()->{if(isDestroyed()||!imageMode||request!=imageHistoryRequest||!blindJobId().isEmpty())return;imageThumbs.removeAllViews();int count=0;JSONObject first=null;
            for(int j=0;j<items.size();j++){JSONObject item=items.get(j);Bitmap bmp=bitmaps.get(j);if(first==null)first=item;View thumb;if(isBlind(item))thumb=blindTile();else{ImageView iv=new ImageView(this);iv.setScaleType(ImageView.ScaleType.CENTER_CROP);iv.setImageBitmap(bmp);iv.setBackground(round(0xffeae5f3,8,0));iv.setClipToOutline(true);thumb=iv;}LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(46),dp(58));lp.rightMargin=dp(5);thumb.setTag(isBlind(item)?blindBatchId(item):item.optString("id"));imageThumbs.addView(thumb,lp);thumb.setOnClickListener(v->{if(!workspaceLocked()){showArchiveImage(item);if(isBlind(item))showBlindDetail(item);}});if(++count>=18)break;}
            if(imageHistoryScroll!=null)imageHistoryScroll.setVisibility(count==0?View.GONE:View.VISIBLE);if(chooseFirst&&first!=null&&!hasImage&&!blindCanvas&&!workspaceLocked())showArchiveImage(first);highlightSelectedThumbnail();});
        });
    }
    private void showImageBatch(long gen,ArrayList<JSONObject> batch){ui(()->{if(gen!=generation)return;imageBatch.clear();imageBatch.addAll(batch);if(!batch.isEmpty())showArchiveImage(batch.get(0));refreshImageHistory(false);if("works".equals(currentPage))renderWorks();});}
    private void showFullImage(){if(blindCanvas||!blindJobId().isEmpty())return;if(!(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable))return;ImageView full=new ImageView(this);full.setAdjustViewBounds(true);full.setImageDrawable(image.getDrawable());new StudioDialogBuilder(this).setView(full).setPositiveButton("閉じる",null).show();}
    private void toggleSelectedFavorite(){JSONObject item=readWork(selectedWork);if(item==null||isBlind(item))return;try{item.put("favorite",!item.optBoolean("favorite"));writeWork(item);imageFavorite.setText(item.optBoolean("favorite")?"★":"☆");}catch(Exception e){toast("保存失敗");}}
    private void showRestoreMenu(){if(workspaceLocked())return;JSONObject item=readWork(selectedWork);if(item==null)return;if(isBlind(item)){showBlindDetail(item);return;}if("import".equals(item.optString("operation"))){toast("元画像に生成条件はありません");return;}new StudioDialogBuilder(this).setTitle("この画像の設定を使う").setItems(new String[]{"すべての生成条件","描きたい内容・描きたくない要素のみ","シード値のみ"},(d,i)->{if(i==0)restoreWork(item,false);else if(i==1){prompt.setText(item.optString("rawPrompt",item.optString("prompt")));negative.setText(item.optString("negative"));refreshCompactImage();}else{seed.setText(item.optString("seed","-1"));refreshCompactImage();toast("シード値を固定しました");}}).show();}
    private void interruptImage(){
        if(!executing||imageInterruptRequested)return;
        if(recoveryNotice||fastResultSignal||!imageInterruptReady||kernel.isEmpty()){offerStopRecovery();return;}
        if(runtime.isEmpty())return;
        final long gen=generation;final String target=runtime,k=kernel;imageInterruptRequested=true;update();state("中断を要求中…");
        catalog.execute(()->{try{JSONObject conn=connectionFor(target);if(!active(gen))return;try(Response r=http.newCall(proxy(conn,"/api/kernels/"+k+"/interrupt").post(RequestBody.create("",JSON)).build()).execute()){if(!r.isSuccessful())throw new IOException("HTTP "+r.code());}note("画像生成の中断を要求しました");clock.postDelayed(()->{if(active(gen)&&imageInterruptRequested){imageInterruptRequested=false;recoveryNotice=true;state("中断の応答待ち · 必要ならもう一度中断できます");update();}},12000);}
        catch(Exception e){if(active(gen)){imageInterruptRequested=false;state("中断要求失敗 · GPUは維持");note("中断要求: "+String.valueOf(e.getMessage()));update();}}});
    }

    private void offerStopRecovery(){
        if(!executing||imageInterruptRequested)return;
        final long gen=generation;final String target=runtime;
        new StudioDialogBuilder(this).setTitle(recoveryNotice||fastResultSignal?"結果確認を中止しますか？":"生成準備を中止しますか？").setMessage("GPUは維持します。処理中ならPythonを停止し、未回収の結果は破棄します。端末に保存済みの作品は残ります。").setNegativeButton("続ける",null).setPositiveButton("中止する",(d,w)->{
            if(!active(gen))return;
            // Before the execute request was submitted, no result can be produced.
            if(getPreferences(0).getString(PENDING,"").isEmpty()&&!imageInterruptReady&&!recoveryNotice&&!fastResultSignal){
                synchronized(MainActivity.this){if(!active(gen))return;if(getPreferences(0).getString(PENDING,"").isEmpty()&&!imageInterruptReady){if(finish(gen,"生成準備を中止 · GPU維持")){WebSocket ws=socket;if(ws!=null)ws.cancel();}return;}}
            }
            imageInterruptRequested=true;update();state("前回の処理を停止中…");
            catalog.execute(()->{try{
                if(!active(gen))return;JSONObject c=connectionFor(target);
                String k=target.equals(kernelRuntime)?kernel:"";
                if(k.isEmpty()){
                    JSONObject pending=new JSONObject(getPreferences(0).getString(PENDING,"{}"));k=pending.optString("kernel");
                }
                if(!active(gen))return;
                if(!k.isEmpty()&&k.matches("[A-Za-z0-9_-]+")){
                    try{request(proxy(c,"/api/kernels/"+k),"DELETE",null);}catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;}
                    if(!active(gen))return;kernel="";kernelRuntime="";
                }else if(!recoveryKernelsIdle(c,""))throw new IOException("以前のPythonを特定できません。GPU管理でランタイムを解放すれば停止できます。");
                if(finish(gen,"結果確認を中止 · GPU維持")){WebSocket ws=socket;if(ws!=null)ws.cancel();}
            }catch(Exception e){if(active(gen)){imageInterruptRequested=false;state("中止できませんでした · GPU管理から解放または再試行");note("結果確認の中止: "+String.valueOf(e.getMessage()));update();}}});
        }).show();
    }
    private boolean recoveryKernelsIdle(JSONObject conn,String known)throws Exception{
        if(!known.isEmpty()){
            try{JSONObject k=request(proxy(conn,"/api/kernels/"+known),"GET",null);return "idle".equals(k.optString("execution_state"))||"dead".equals(k.optString("execution_state"));}
            catch(IOException e){if(String.valueOf(e.getMessage()).startsWith("HTTP 404"))return true;throw e;}
        }
        // Legacy pending records have no kernel ID. Only accept an authoritative idle/empty list.
        try(Response response=http.newCall(proxy(conn,"/api/kernels").get().build()).execute()){
            if(!response.isSuccessful()||response.body()==null)return false;
            JSONArray kernels=new JSONArray(response.body().string());
            for(int i=0;i<kernels.length();i++){JSONObject k=kernels.getJSONObject(i);String state=k.optString("execution_state");if(!"idle".equals(state)&&!"dead".equals(state))return false;}
            return true;
        }
    }

    private void showImageActions(){
        JSONObject item=readWork(selectedWork);if(item==null)return;if(isBlind(item)){showBlindDetail(item);return;}if(workspaceLocked()){showWorkDetail(item);return;}
        ScrollView scroll=new ScrollView(this);LinearLayout body=column();body.setPadding(dp(14),dp(6),dp(14),dp(8));scroll.addView(body);
        LinearLayout summary=card(body,BG);sectionHeading(summary,"import".equals(item.optString("operation"))?"元画像":"選択中の画像","image");studioText(summary,item.optString("width")+" × "+item.optString("height")+" px",14,STUDIO_MUTED,false);
        AlertDialog d=new StudioDialogBuilder(this).setTitle("画像の編集").setView(scroll).setNegativeButton("閉じる",null).create();
        LinearLayout edit=card(body,BG);sectionHeading(edit,"描き直す","edit");
        actionTile(edit,"部分修正","選択した範囲をプロンプトで変更","edit",()->{d.dismiss();openMaskEditor();});
        actionTile(edit,"描き込みを増やす","元画像をベースに再生成","image",()->{d.dismiss();prepareEnhance(item);});
        actionTile(edit,"外側を描く","キャンバスを拡張して描画","ratio",()->{d.dismiss();prepareOutpaint(item);});
        LinearLayout output=card(body,BG);sectionHeading(output,"活用する","layers");
        actionTile(output,"2枚を比較","履歴の画像と見比べる","copy",()->{d.dismiss();compareImage(item);});
        actionTile(output,"画像の詳細","サイズ・生成条件・整理","text",()->{d.dismiss();showWorkDetail(item);});
        actionTile(output,"端末に保存","元のPNGをそのまま書き出す","download",()->{d.dismiss();exportWork(item);});
        actionTile(output,"動画にする","開始画像として使用","image",()->{d.dismiss();animateCurrentImage();});
        actionTile(output,"高解像度化","AI拡大・端末内拡大","ratio",()->{d.dismiss();chooseUpscale(item);});d.show();
    }
    private void actionTile(LinearLayout parent,String title,String hint,String icon,Runnable action){
        LinearLayout r=row();r.setGravity(Gravity.CENTER_VERTICAL);r.setPadding(dp(10),dp(9),dp(10),dp(9));r.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x188246f5),round(Color.WHITE,12,0),null));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(6);parent.addView(r,lp);r.addView(new StudioIconView(icon,PURPLE),new LinearLayout.LayoutParams(dp(24),dp(24)));LinearLayout labels=column();labels.setPadding(dp(10),0,dp(6),0);r.addView(labels,new LinearLayout.LayoutParams(0,-2,1));studioText(labels,title,15,INK,true);studioText(labels,hint,12,STUDIO_MUTED,false);TextView arrow=studioText(r,"›",20,PURPLE,true);arrow.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));r.setOnClickListener(v->action.run());
    }
    private void compareImage(JSONObject first){if(isBlind(first))return;ArrayList<JSONObject> items=new ArrayList<>();ArrayList<String> names=new ArrayList<>();for(JSONObject item:listWorks())if("image".equals(item.optString("type"))&&!isBlind(item)&&!item.optString("id").equals(first.optString("id"))){items.add(item);names.add(workTitle(item));if(items.size()>=50)break;}if(items.isEmpty()){toast("比較する画像がありません");return;}new StudioDialogBuilder(this).setTitle("比較する画像").setItems(names.toArray(new String[0]),(d,i)->{LinearLayout body=row();for(JSONObject x:new JSONObject[]{first,items.get(i)}){ImageView iv=new ImageView(this);iv.setAdjustViewBounds(true);iv.setScaleType(ImageView.ScaleType.FIT_CENTER);iv.setImageBitmap(decodeSmall(workMedia(x),640));body.addView(iv,new LinearLayout.LayoutParams(0,dp(340),1));}new StudioDialogBuilder(this).setTitle("画像を比較").setView(body).setPositiveButton("閉じる",null).show();}).show();}
    private void prepareEnhance(JSONObject item){restoreWork(item,true);int w=item.optInt("width",1024),h=item.optInt("height",1024);double scale=Math.min(1.5,IMAGE_MAX_EDGE/(double)Math.max(w,h));width.setText(""+Math.max(256,((int)(w*scale)/8)*8));height.setText(""+Math.max(256,((int)(h*scale)/8)*8));imageStrength.setText("0.25");renderImageControls();toast("描き込み強化の条件を設定しました。生成を押してください");}
    private void chooseUpscale(JSONObject item){
        if(workspaceLocked())return;new StudioDialogBuilder(this).setTitle("高解像度化").setItems(new String[]{"AIで2倍（GPU使用）","AIで4倍（GPU使用）","端末で拡大（CU不要）"},(d,i)->{if(i==2)chooseLocalUpscale(item);else launchUpscale(item,i==0?2:4);}).setNegativeButton("取消",null).show();
    }
    private void launchUpscale(JSONObject item,int factor){
        if(workspaceLocked())return;
        try{
            File media=workMedia(item);if(media==null||!media.isFile())throw new IOException("画像がありません");
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(media.getAbsolutePath(),o);int w=o.outWidth,h=o.outHeight;
            if(w<=0||h<=0||(long)w*h*factor*factor>25_000_000L||Math.max(w,h)*factor>8192||media.length()>24L*1024*1024)throw new IOException("拡大後の画像が大きすぎます");
            Bitmap original=BitmapFactory.decodeFile(media.getAbsolutePath());if(original==null)throw new IOException("画像を読み込めません");String src=storeInput(original);if(w>1536||h>1536)throw new IOException("AI拡大の入力は最大1536pxです");
            String encoded=android.util.Base64.encodeToString(readInput(src),android.util.Base64.NO_WRAP);
            String srModel="caidas/swin2SR-classical-sr-x"+factor+"-64";openMode(true);
            draftWork=obj("id",UUID.randomUUID().toString(),"type","image","operation","upscale","created",System.currentTimeMillis(),"model",srModel,"prompt","AI高解像度化 "+factor+"倍","width",w*factor,"height",h*factor,"source",src,"parent",item.optString("id"),"factor",factor);
            String code="# STUDIO_UPSCALE\nimport base64,io,torch,os,uuid,json\nfrom PIL import Image\nfrom transformers import Swin2SRForImageSuperResolution,Swin2SRImageProcessor\nstudio_sr_source=Image.open(io.BytesIO(base64.b64decode("+pythonText(encoded)+"))).convert('RGB')\nstudio_sr_model_id="+pythonText(srModel)+"\nstudio_sr_factor="+factor+"\n"+upscaleCode();
            launchGeneration(code);
        }catch(Exception|OutOfMemoryError e){toast("高解像度化："+e.getMessage());}
    }
    private String upscaleCode(){return "def studio_upscale():\n    import gc\n    studio_park_models('upscale')\n    gc.collect();torch.cuda.empty_cache()\n    print('STUDIO_STAGE:高解像度化モデルを読み込み中…',flush=True)\n    processor=Swin2SRImageProcessor.from_pretrained(studio_sr_model_id,token=False)\n    model=Swin2SRForImageSuperResolution.from_pretrained(studio_sr_model_id,use_safetensors=True,token=False).eval().to('cuda')\n    image=studio_sr_source\n    w,h=image.size\n    scale=studio_sr_factor\n    out=Image.new('RGB',(w*scale,h*scale))\n    tile=192;overlap=24\n    total=((w+tile-1)//tile)*((h+tile-1)//tile);done=0\n    for y in range(0,h,tile):\n        for x in range(0,w,tile):\n            x1=min(w,x+tile);y1=min(h,y+tile)\n            a=max(0,x-overlap);b=max(0,y-overlap);c=min(w,x1+overlap);d=min(h,y1+overlap)\n            patch=image.crop((a,b,c,d))\n            inputs=processor(patch,return_tensors='pt').pixel_values.to('cuda')\n            with torch.inference_mode(): prediction=model(pixel_values=inputs).reconstruction[0].detach().float().cpu().clamp(0,1)\n            pixels=(prediction.permute(1,2,0).numpy()*255).round().astype('uint8')\n            enlarged=Image.fromarray(pixels).crop(((x-a)*scale,(y-b)*scale,(x1-a)*scale,(y1-b)*scale))\n            out.paste(enlarged,(x*scale,y*scale))\n            done+=1;print('STUDIO_STAGE:高解像度化 '+str(done)+'/'+str(total),flush=True)\n    name='studio-image-'+str(uuid.uuid4())+'.png'\n    out.save(name,format='PNG',compress_level=3)\n    return {'kind':'images','items':[{'file':name,'size':os.path.getsize(name),'seed':-1,'sampler':'Swin2SR','revision':''}]}\nstudio_result=studio_upscale()\n";}
    private void chooseLocalUpscale(JSONObject item){new StudioDialogBuilder(this).setTitle("高解像度化").setMessage("AIによる超解像ではなく、端末内で補間して拡大します。CUは消費しません。").setItems(new String[]{"2倍","4倍"},(d,i)->{int factor=i==0?2:4;catalog.execute(()->{try{File src=workMedia(item);Bitmap bmp=BitmapFactory.decodeFile(src.getAbsolutePath());long pixels=(long)bmp.getWidth()*bmp.getHeight()*factor*factor;if(pixels>32_000_000L)throw new IOException("拡大サイズが端末のメモリ制限を超えます");Bitmap out=Bitmap.createScaledBitmap(bmp,bmp.getWidth()*factor,bmp.getHeight()*factor,true);JSONObject entry=new JSONObject(item.toString());entry.put("id",UUID.randomUUID().toString()+"-0");entry.put("parent",item.optString("id"));entry.put("title","");entry.put("favorite",false);entry.put("created",System.currentTimeMillis());entry.put("completed",System.currentTimeMillis());entry.put("operation","resize");entry.put("width",out.getWidth());entry.put("height",out.getHeight());try(OutputStream stream=new FileOutputStream(workMedia(entry))){if(!out.compress(Bitmap.CompressFormat.PNG,1,stream))throw new IOException("保存失敗");}writeWork(entry);ui(()->{if(!workspaceLocked()){refreshImageHistory(false);showArchiveImage(entry);}toast("拡大画像を保存しました");});}catch(Exception|OutOfMemoryError e){ui(()->toast("高解像度化失敗："+e.getMessage()));}});}).setNegativeButton("取消",null).show();}
    private void prepareOutpaint(JSONObject item){if(workspaceLocked())return;new StudioDialogBuilder(this).setTitle("画像の外側を描く").setItems(new String[]{"左右に広げる","上下に広げる","四辺に広げる"},(d,i)->{try{Bitmap original=BitmapFactory.decodeFile(workMedia(item).getAbsolutePath());int ow=original.getWidth(),oh=original.getHeight();int w=Math.max(256,Math.min(IMAGE_MAX_EDGE,((int)Math.ceil((i==1?ow:ow*1.5)/8.0))*8)),h=Math.max(256,Math.min(IMAGE_MAX_EDGE,((int)Math.ceil((i==0?oh:oh*1.5)/8.0))*8));if(w<ow||h<oh||w<=ow&&h<=oh)throw new IOException("拡張できる余白がありません");Bitmap source=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888),mask=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);Canvas sc=new Canvas(source),mc=new Canvas(mask);sc.drawColor(0xff808080);mc.drawColor(Color.WHITE);float x=(w-ow)/2f,y=(h-oh)/2f;sc.drawBitmap(original,x,y,null);Paint p=new Paint();p.setColor(Color.BLACK);mc.drawRect(x,y,x+ow,y+oh,p);showRegionPromptWindow("外側を描くプロンプト","",false,(value,base)->{try{prepareMaskedWork(item,source,mask,w,h);imageRegionPrompt=value;regionUseBase=base;renderImageControls();rememberDraft();}catch(Exception ex){toast(ex.getMessage());}});}catch(Exception e){toast("拡張できません："+e.getMessage());}}).show();}
    private void prepareMaskedWork(JSONObject item,Bitmap source,Bitmap mask,int w,int h)throws Exception{if(w>IMAGE_MAX_EDGE||h>IMAGE_MAX_EDGE||w<256||h<256||w%8!=0||h%8!=0)throw new IOException("部分修正は256〜3072px、8の倍数の画像に対応します");if(!"upscale".equals(item.optString("operation"))&&!"resize".equals(item.optString("operation")))restoreWork(item,false);parentWork=item.optString("id");imageSourcePath=storeInput(source);imageMaskPath=storeInput(mask);imageEditMode="mask";width.setText(""+w);height.setText(""+h);imageStrength.setText("0.85");seed.setText("-1");renderImageControls();rememberDraft();}
    private interface RegionPromptAction{void apply(String text,boolean useBase);}
    private void editRegionPrompt(){if(imageDraftLocked()||!"mask".equals(imageEditMode))return;showRegionPromptWindow("部分修正のプロンプト",imageRegionPrompt,regionUseBase,(text,base)->{imageRegionPrompt=text;regionUseBase=base;renderImageControls();rememberDraft();});}
    private void showRegionPromptWindow(String heading,String initial,boolean base,RegionPromptAction action){
        if(imageDraftLocked())return;LinearLayout body=column();body.setPadding(dp(18),dp(5),dp(18),dp(10));studioText(body,"選択した範囲に描きたい内容",13,STUDIO_MUTED,true);studioGap(body,7);EditText local=field(body,"例：blue eyes, red ribbon",initial);local.setMinLines(4);local.setBackground(round(0xfff5f3f8,12,0));LinearLayout tools=row();body.addView(tools);TextView tr=studioLink(tools,"日本語 → 英語",()->{String original=local.getText().toString();translateJapanese(original,result->{if(original.equals(local.getText().toString()))local.setText(result);});});tr.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));TextView tags=studioLink(tools,"＋ タグ",()->browseTags(local));tags.setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));CheckBox include=new CheckBox(this);include.setText("元のプロンプトも併用する");include.setChecked(base);body.addView(include);studioText(body,"範囲外は元画像を維持します。",12,STUDIO_MUTED,false);
        AlertDialog dialog=new StudioDialogBuilder(this).setTitle(heading).setView(body).setPositiveButton("適用",null).setNegativeButton("取消",null).create();dialog.show();dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String text=local.getText().toString().trim();if(text.isEmpty()){local.setError("変更内容を入力してください");return;}if(imageDraftLocked())return;action.apply(text,include.isChecked());dialog.dismiss();});
    }
    private void openMaskEditor(){if(workspaceLocked())return;JSONObject item=readWork(selectedWork);if(item==null||isBlind(item))return;Bitmap original=decodeSmall(workMedia(item),1024);if(original==null)return;MaskEditor editor=new MaskEditor(original);LinearLayout body=column();body.setPadding(dp(10),0,dp(10),dp(8));caption(body,"描き直したい範囲を指で塗ってください");body.addView(editor,new LinearLayout.LayoutParams(-1,dp(350)));SeekBar brush=new SeekBar(this);brush.setMax(100);brush.setProgress(22);body.addView(brush);brush.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}public void onProgressChanged(SeekBar s,int x,boolean u){editor.brush=Math.max(5,x);}});LinearLayout actions=row();body.addView(actions);Button undo=button(actions,"取り消す",v->editor.undo());undo.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));Button clear=button(actions,"すべて消す",v->editor.clear());clear.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));new StudioDialogBuilder(this).setTitle("部分修正").setView(body).setPositiveButton("修正範囲を決定",(d,i)->{try{if(editor.strokes.isEmpty())throw new IOException("修正範囲を塗ってください");Bitmap source=BitmapFactory.decodeFile(workMedia(item).getAbsolutePath());int sw=Math.max(256,Math.min(IMAGE_MAX_EDGE,Math.round(source.getWidth()/8f)*8)),sh=Math.max(256,Math.min(IMAGE_MAX_EDGE,Math.round(source.getHeight()/8f)*8));Bitmap aligned=Bitmap.createScaledBitmap(source,sw,sh,true);Bitmap mask=Bitmap.createScaledBitmap(editor.mask(),sw,sh,true);showRegionPromptWindow("部分修正のプロンプト","",false,(value,base)->{try{prepareMaskedWork(item,aligned,mask,sw,sh);imageRegionPrompt=value;regionUseBase=base;renderImageControls();rememberDraft();toast("修正条件を設定しました。生成を押してください");}catch(Exception ex){toast(ex.getMessage());}});}catch(Exception e){toast(e.getMessage());}}).setNegativeButton("取消",null).show();}
    private class MaskEditor extends View{
        final Bitmap original;final ArrayList<Path> strokes=new ArrayList<>();final ArrayList<Float> widths=new ArrayList<>();final RectF area=new RectF();final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);float brush=22;Path current;
        MaskEditor(Bitmap b){super(MainActivity.this);original=b;setBackgroundColor(0xfff0edf6);}
        @Override protected void onDraw(Canvas c){super.onDraw(c);float scale=Math.min((float)getWidth()/original.getWidth(),(float)getHeight()/original.getHeight());float w=original.getWidth()*scale,h=original.getHeight()*scale;area.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);c.drawBitmap(original,null,area,null);c.save();c.clipRect(area);c.translate(area.left,area.top);c.scale(scale,scale);paint.setColor(0xaa8246f5);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);for(int i=0;i<strokes.size();i++){paint.setStrokeWidth(widths.get(i));c.drawPath(strokes.get(i),paint);}c.restore();}
        @Override public boolean onTouchEvent(android.view.MotionEvent e){if(area.width()<=0)return false;float scale=area.width()/original.getWidth(),x=Math.max(0,Math.min(original.getWidth(),(e.getX()-area.left)/scale)),y=Math.max(0,Math.min(original.getHeight(),(e.getY()-area.top)/scale));if(e.getAction()==MotionEvent.ACTION_DOWN){if(!area.contains(e.getX(),e.getY()))return false;getParent().requestDisallowInterceptTouchEvent(true);current=new Path();current.moveTo(x,y);current.lineTo(x+.1f,y+.1f);strokes.add(current);widths.add(brush/scale);}else if(e.getAction()==MotionEvent.ACTION_MOVE&&current!=null)current.lineTo(x,y);else if(e.getAction()==MotionEvent.ACTION_UP||e.getAction()==MotionEvent.ACTION_CANCEL){current=null;getParent().requestDisallowInterceptTouchEvent(false);}invalidate();return true;}
        void undo(){if(!strokes.isEmpty()){strokes.remove(strokes.size()-1);widths.remove(widths.size()-1);invalidate();}}void clear(){strokes.clear();widths.clear();invalidate();}
        Bitmap mask(){Bitmap b=Bitmap.createBitmap(original.getWidth(),original.getHeight(),Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);c.drawColor(Color.BLACK);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setStyle(Paint.Style.STROKE);p.setColor(Color.WHITE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);for(int i=0;i<strokes.size();i++){p.setStrokeWidth(widths.get(i));c.drawPath(strokes.get(i),p);}return b;}
    }
    private JSONObject getImageItem(long gen,JSONObject conn,JSONObject item,int index)throws Exception{
        if(!active(gen))throw new IOException("画像受信中断");JSONObject meta=activeWork;if(meta!=null){String key=meta.optString("id")+"-"+index;JSONObject prior=readWork(key);if(prior!=null){File media=workMedia(prior);if(media!=null&&media.isFile()&&media.length()==item.getLong("size")&&prior.optLong("seed",-2)==item.getLong("seed")&&active(gen))return prior;}}
        byte[] bytes=receivePng(gen,conn,item.getString("file"),item.getLong("size"));if(!active(gen))throw new IOException("画像受信中断");
        return archiveImage(gen,bytes,item.getLong("seed"),index,item.optString("sampler"),item.optString("revision"));
    }
    private void receiveInlineImage(long gen,JSONObject item){if(!active(gen))return;try{int index=item.getInt("index");long size=item.getLong("size");if(index<0||index>=8||size<8||size>2097152)return;byte[] bytes=android.util.Base64.decode(item.getString("png"),android.util.Base64.DEFAULT);if(bytes.length!=size||bytes[0]!=(byte)0x89||bytes[1]!=0x50||bytes[2]!=0x4e||bytes[3]!=0x47)throw new IOException("Inline PNG不一致");JSONObject entry=archiveImage(gen,bytes,item.getLong("seed"),index,item.optString("sampler"),item.optString("revision"));note("画像を直接受信: "+(index+1));if(!isBlind(entry))ui(()->{if(gen!=generation||!imageMode||!blindJobId().isEmpty())return;refreshImageHistory(false);showArchiveImage(entry);});}catch(Exception e){note("画像直接受信失敗: "+e.getClass().getSimpleName());}}
    private void receiveEarlyImage(long gen,String target,JSONObject item){
        if(!active(gen))return;try{int index=item.getInt("index");if(index<0||index>=8)return;JSONObject entry=getImageItem(gen,resultConnection(target),item,index);if(!isBlind(entry))ui(()->{if(gen!=generation||!imageMode||!blindJobId().isEmpty())return;refreshImageHistory(false);showArchiveImage(entry);});}catch(Exception e){note("途中画像取得: "+e.getClass().getSimpleName()+" "+String.valueOf(e.getMessage())+" · 完了時に再取得");}
    }
    private byte[] receivePng(long gen,JSONObject conn,String name,long size)throws Exception{
        if(!name.matches("studio-image-[a-f0-9-]+\\.png")||size<1||size>40L*1024*1024)throw new IOException("Invalid image file");
        for(String prefix:new String[]{"/files/","/files/content/"}){
            try(Response response=http.newCall(proxy(conn,prefix+name).build()).execute()){
                if(!response.isSuccessful()||response.body()==null){if(response.code()==401||response.code()==403)throw new IOException("PNG HTTP "+response.code());note("PNG直接取得 HTTP "+response.code()+" · 別経路を試します");continue;}
                try(InputStream in=response.body().byteStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[65536];int n;long total=0;while((n=in.read(buffer))!=-1){if(!active(gen))throw new IOException("画像受信中断");total+=n;if(total>size)throw new IOException("画像サイズ不一致");out.write(buffer,0,n);}if(total!=size)throw new IOException("画像サイズ不一致");byte[] bytes=out.toByteArray();if(bytes.length<8||bytes[0]!=(byte)0x89||bytes[1]!=0x50||bytes[2]!=0x4e||bytes[3]!=0x47)throw new IOException("PNG形式不一致");return bytes;}
            }
        }
        JSONObject result;try{result=request(proxy(conn,"/api/contents/"+name+"?type=file&format=base64&content=1"),"GET",null);}catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;result=request(proxy(conn,"/api/contents/content/"+name+"?type=file&format=base64&content=1"),"GET",null);}
        byte[] bytes=android.util.Base64.decode(result.getString("content"),android.util.Base64.DEFAULT);if(bytes.length!=size)throw new IOException("画像サイズ不一致");return bytes;
    }
    private Request.Builder hfRequest(String url){Request.Builder b=new Request.Builder().url(url);String credential=hfAccess;if(!credential.isEmpty())b.header("Authorization","Bearer "+credential);return b;}
    private android.util.AtomicFile hfCredentialFile(){return new android.util.AtomicFile(new File(getNoBackupFilesDir(),"hf-credential.v1"));}
    private javax.crypto.SecretKey hfCredentialKey(boolean create)throws Exception{
        java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");store.load(null);
        java.security.Key existing=store.getKey(HF_KEY_ALIAS,null);
        if(existing instanceof javax.crypto.SecretKey)return (javax.crypto.SecretKey)existing;
        if(!create)throw new java.security.GeneralSecurityException("HF key unavailable");
        javax.crypto.KeyGenerator generator=javax.crypto.KeyGenerator.getInstance("AES","AndroidKeyStore");
        generator.init(new android.security.keystore.KeyGenParameterSpec.Builder(HF_KEY_ALIAS,android.security.keystore.KeyProperties.PURPOSE_ENCRYPT|android.security.keystore.KeyProperties.PURPOSE_DECRYPT).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }
    private void saveHfCredential(String credential,String username)throws Exception{
        javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,hfCredentialKey(true));
        byte[] data=cipher.doFinal(obj("token",credential,"user",username).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        JSONObject stored=obj("iv",android.util.Base64.encodeToString(cipher.getIV(),android.util.Base64.NO_WRAP),"data",android.util.Base64.encodeToString(data,android.util.Base64.NO_WRAP));
        android.util.AtomicFile file=hfCredentialFile();FileOutputStream out=file.startWrite();
        try{out.write(stored.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));file.finishWrite(out);}catch(Exception ex){file.failWrite(out);throw ex;}
        hfRemembered=true;
    }
    private void restoreHfCredential(){
        try{
            android.util.AtomicFile file=hfCredentialFile();if(!file.getBaseFile().exists())return;
            JSONObject stored=new JSONObject(new String(file.readFully(),java.nio.charset.StandardCharsets.UTF_8));
            byte[] iv=android.util.Base64.decode(stored.getString("iv"),android.util.Base64.DEFAULT),data=android.util.Base64.decode(stored.getString("data"),android.util.Base64.DEFAULT);
            javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");cipher.init(javax.crypto.Cipher.DECRYPT_MODE,hfCredentialKey(false),new javax.crypto.spec.GCMParameterSpec(128,iv));
            JSONObject decoded=new JSONObject(new String(cipher.doFinal(data),java.nio.charset.StandardCharsets.UTF_8));
            String value=decoded.getString("token");if(!value.matches("hf_[A-Za-z0-9]{12,}"))throw new IOException("Invalid stored credential");
            hfAccess=value;hfUser=decoded.optString("user");hfRemembered=true;logBuffer.append("HF credential: restored from encrypted storage\n");
        }catch(Exception ex){hfAccess="";hfUser="";hfRemembered=false;logBuffer.append("HF credential restore failed; re-enter token\n");}
    }
    private void clearStoredHfCredential()throws Exception{
        java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");store.load(null);if(store.containsAlias(HF_KEY_ALIAS))store.deleteEntry(HF_KEY_ALIAS);
        android.util.AtomicFile file=hfCredentialFile();file.delete();hfRemembered=false;
    }
    private void refreshHfAccount(){if(hfAccountButton!=null)hfAccountButton.setText(hfAccess.isEmpty()?"Hugging Face認証":"Hugging Face · "+(hfUser.isEmpty()?"認証済み":hfUser)+(hfRemembered?" · 保存済み":" · 一時認証"));}
    private void openHfPage(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)));}catch(Exception e){toast("ブラウザを開けません");}}
    private void showHfAccount(){
        if(workspaceLocked()){toast("処理完了後に認証してください");return;}
        LinearLayout body=column();body.setPadding(dp(18),dp(6),dp(18),dp(10));caption(body,"認証が必要なモデルとその依存モデルを利用するための読み取りトークン。モデル配布元の利用条件への同意も必要です。トークンは端末のAndroid Keystoreで暗号化して保存できます。実行時にColabへ送ります。");
        Button tokenPage=button(body,"Hugging Faceでトークンを作成",v->openHfPage("https://huggingface.co/settings/tokens"));setStudioButtonIcon(tokenPage,"external");
        EditText input=field(body,"Read token (hf_…)","");input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);input.setSaveEnabled(false);CheckBox remember=new CheckBox(this);remember.setText("この端末に暗号化して保存する");remember.setChecked(true);body.addView(remember);caption(body,"解除すると保存済みトークンも消去します。");
        AlertDialog d=new StudioDialogBuilder(this).setTitle("Hugging Face認証").setView(body).setNegativeButton("取消",null).setNeutralButton("解除",(dlg,w)->{hfAccess="";hfUser="";try{clearStoredHfCredential();toast("Hugging Face認証を解除しました");}catch(Exception ex){toast("保存済み認証の消去に失敗しました。端末設定からアプリデータを消去してください");}refreshHfAccount();}).setPositiveButton("認証する",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn->{String value=input.getText().toString().trim();if(!value.matches("hf_[A-Za-z0-9]{12,}")){input.setError("有効な読み取りトークンを入力してください");return;}d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);catalog.execute(()->{try{JSONObject who=request(new Request.Builder().url("https://huggingface.co/api/whoami-v2").header("Authorization","Bearer "+value),"GET",null);String username=who.optString("name");ui(()->{if(isDestroyed()||!d.isShowing())return;hfAccess=value;hfUser=username;String storage="";try{if(remember.isChecked())saveHfCredential(value,username);else clearStoredHfCredential();storage=hfRemembered?" · 保存済み":" · 一時認証";}catch(Exception ex){hfRemembered=false;try{clearStoredHfCredential();}catch(Exception ignored){}storage=" · 暗号化保存失敗（再起動時に再認証）";}input.setText("");refreshHfAccount();d.dismiss();toast("Hugging Face認証成功"+(username.isEmpty()?"":" · "+username)+storage);});}catch(Exception ex){ui(()->{if(!d.isShowing())return;input.setError("認証できません。トークンまたは通信を確認してください");d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);});}});}));d.show();
    }
    private boolean hfGated(JSONObject info){return info.optBoolean("private")||(info.has("gated")&&!info.isNull("gated")&&!"false".equalsIgnoreCase(info.optString("gated")));}
    private void checkHfRepoAccess(String id,String credential)throws Exception{
        String base=id.split("::",2)[0];if(!base.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")||base.contains(".."))throw new IOException("モデルIDを確認してください");
        Request.Builder b=new Request.Builder().url("https://huggingface.co/api/models/"+base+"/auth-check");
        if(!credential.isEmpty())b.header("Authorization","Bearer "+credential);
        try(Response response=http.newCall(b.get().build()).execute()){
            int status=response.code();
            if(response.isSuccessful())return;
            if(status==401||status==403)throw new IOException("HTTP "+status+" · "+(credential.isEmpty()?"Hugging FaceのReadトークンを登録してください":"モデルの利用許可、トークンの権限、アカウントを確認してください"));
            if(status==404)throw new IOException("HTTP 404 · モデルが存在しないか閲覧権限がありません");
            throw new IOException("HTTP "+status+" · Hugging Faceへの接続を確認してください");
        }
    }
    private void showHfRepoCheck(){
        if(workspaceLocked()){toast("処理完了後に確認してください");return;}
        LinearLayout body=column();body.setPadding(dp(18),dp(6),dp(18),dp(10));
        caption(body,"GPUやCUを消費せず、モデルのダウンロード権限を確認します。現在のアカウント: "+(hfAccess.isEmpty()?"未認証":hfUser.isEmpty()?"認証済み":hfUser));
        String current=model!=null?model.getText().toString().trim():"";if(current.contains("::"))current=current.split("::",2)[0];
        EditText id=field(body,"モデルID",current);
        TextView result=caption(body,"");Button pageButton=button(body,"モデルの利用条件・ファイルを開く",v->{String value=id.getText().toString().trim();if(value.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")&&!value.contains(".."))openHfPage("https://huggingface.co/"+value+"/tree/main");else toast("モデルIDを確認してください");});setStudioButtonIcon(pageButton,"external");
        AlertDialog d=new StudioDialogBuilder(this).setTitle("モデルアクセス確認").setView(body).setNegativeButton("閉じる",null).setPositiveButton("確認",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn->{String value=id.getText().toString().trim(),credential=hfAccess;btn.setEnabled(false);result.setText("確認中…");catalog.execute(()->{String message;boolean ok;try{checkHfRepoAccess(value,credential);message="アクセス許可あり · ダウンロード可能";ok=true;}catch(Exception ex){message=String.valueOf(ex.getMessage());ok=false;}final String out=message;final boolean success=ok;ui(()->{if(!d.isShowing())return;result.setText(out);result.setTextColor(success?0xff147b64:0xffb42318);btn.setEnabled(true);});});}));d.show();
    }
    private void buildLibrary(){
        LinearLayout p=page("library");pageHeading(p,"モデルライブラリ","Hugging Face・保存済みモデル","layers");hfAccountButton=button(p,"Hugging Face認証",v->showHfAccount());setStudioButtonIcon(hfAccountButton,"external");refreshHfAccount();Button hfCheck=button(p,"モデルアクセス確認（CU不要）",v->showHfRepoCheck());setStudioButtonIcon(hfCheck,"check");
        LinearLayout cloud=card(p,0xfff4f7ff);LinearLayout cloudHead=row();cloudHead.setGravity(Gravity.CENTER_VERTICAL);cloud.addView(cloudHead);cloudHead.addView(new StudioIconView("download",tintFor(cloud)),new LinearLayout.LayoutParams(dp(22),dp(22)));LinearLayout cloudLabels=column();cloudLabels.setPadding(dp(10),0,dp(8),0);cloudHead.addView(cloudLabels,new LinearLayout.LayoutParams(0,-2,1));title(cloudLabels,"Google Drive",16);caption(cloudLabels,"任意のモデルバックアップ");
        driveConnect=button(cloudHead,"接続",v->connectModelDrive());driveConnect.setTextSize(12);driveConnect.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        storageStatus=caption(cloud,"端末保存は画像チェックポイント対応");
        storageCancel=button(cloud,"ダウンロードを中止",v->{Call call=storageCall;if(call!=null)call.cancel();});storageCancel.setVisibility(View.GONE);
        LinearLayout searchPanel=card(p,BG);sectionHeading(searchPanel,"モデルを探す","search");LinearLayout filters=row();searchPanel.addView(filters);
        libraryType=button(filters,"文章　⌄",v->new StudioDialogBuilder(this).setTitle("モデルの種類").setItems(new String[]{"文章","画像","動画"},(d,i)->{libraryImages=i==1;libraryVideo=i==2;renderLibrary();}).show());libraryType.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        storageFilter=button(filters,"すべて",v->{savedOnly=!savedOnly;renderLibrary();});storageFilter.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        studioGap(searchPanel,10);search=field(searchPanel,"モデル名・キーワード・ID","");LinearLayout searchActions=row();searchPanel.addView(searchActions);Button searchGo=button(searchActions,"検索",v->searchModels());searchGo.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));accent(searchGo,tintFor(searchPanel));Button addId=button(searchActions,"IDで追加",v->{String id=search.getText().toString().trim();if(libraryVideo){if(isVideoModel(id)){addVideoModel(id);renderLibrary();}else toast("owner/model 形式で指定してください");return;}if(validModel(id)&&(libraryImages||!id.contains("::"))){if(libraryImages){startImageGuide(id);return;}addModel(id,libraryImages);renderLibrary();}else toast("owner/model または画像モデルの owner/model::file.safetensors / .gguf");});addId.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));setStudioButtonIcon(searchGo,"search");setStudioButtonIcon(addId,"plus");setStudioButtonIcon(libraryType,"layers");spaceRowChildren(filters);spaceRowChildren(searchActions);
        libraryHint=caption(p,"");libraryRows=column();p.addView(libraryRows);
    }
    private boolean ggufModel(String id){return id.toLowerCase(Locale.ROOT).endsWith(".gguf")||id.toLowerCase(Locale.ROOT).contains("gguf");}
    private boolean validModel(String id){return id.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:::[A-Za-z0-9_. /-]+\\.(?:safetensors|gguf))?")&&!id.contains("..");}
    private String libKey(boolean pic){return pic?"imageLibrary":"textLibrary";}
    private LinkedHashSet<String> models(boolean pic){LinkedHashSet<String> s=new LinkedHashSet<>();s.add(pic?"stabilityai/sd-turbo":"Qwen/Qwen2.5-0.5B-Instruct");s.add(pic?"stabilityai/stable-diffusion-xl-base-1.0":"Qwen/Qwen2.5-1.5B-Instruct");s.add(pic?"stable-diffusion-v1-5/stable-diffusion-v1-5":"Qwen/Qwen2.5-7B-Instruct");if(pic){s.add("LyliaEngine/waiIllustriousSDXL_v170");s.add("cagliostrolab/animagine-xl-4.0");s.add("stabilityai/sdxl-turbo");s.add("black-forest-labs/FLUX.1-schnell");s.add("black-forest-labs/FLUX.2-klein-4B");s.add("black-forest-labs/FLUX.2-klein-base-4B");s.add("unsloth/FLUX.2-klein-4B-GGUF");s.add("unsloth/FLUX.2-klein-base-4B-GGUF");}s.addAll(new TreeSet<>(getPreferences(0).getStringSet(libKey(pic),Collections.emptySet())));return s;}
    private void addModel(String id,boolean pic){Set<String> s=new HashSet<>(getPreferences(0).getStringSet(libKey(pic),Collections.emptySet()));s.add(id);getPreferences(0).edit().putStringSet(libKey(pic),s).apply();}
    private boolean driveReady(){return directDriveReady();}
    private String driveKey(String id){return "driveCache.v1."+id;}
    private boolean driveSaved(String id){return getPreferences(0).contains(driveKey(id));}
    private boolean isVideoModel(String id){return validModel(id)&&!id.contains("::");}
    private LinkedHashSet<String> videoModels(){LinkedHashSet<String> ids=new LinkedHashSet<>(Arrays.asList(WAN22,WAN,WAN14,WAN14I,LTX,COG,COGI));ids.addAll(new TreeSet<>(getPreferences(0).getStringSet("videoLibrary.v1",Collections.emptySet())));return ids;}
    private void addVideoModel(String id){if(!isVideoModel(id))return;Set<String> ids=new HashSet<>(getPreferences(0).getStringSet("videoLibrary.v1",Collections.emptySet()));ids.add(id);getPreferences(0).edit().putStringSet("videoLibrary.v1",ids).apply();}
    private boolean videoImageOnly(String id){String n=id.toLowerCase(Locale.ROOT);return n.contains("-i2v")||n.contains("image-to-video")||n.contains("img2vid");}
    private boolean videoTextOnly(String id){String n=id.toLowerCase(Locale.ROOT);return n.contains("-t2v")||n.contains("text-to-video")||COG.equals(id);}
    private void useVideoModel(String id){if(!isVideoModel(id)||workspaceLocked())return;addVideoModel(id);videoModel=id;if(videoImageOnly(id))videoFromImage=true;else if(videoTextOnly(id))videoFromImage=false;getPreferences(0).edit().putString("videoModel.v1",id).apply();applyVideoPreset(1);renderVideoMode();}
    private void openVideoLibrary(){libraryVideo=true;libraryImages=false;showPage("library");}
    private void modelRow(String id,String desc,boolean pic){
        boolean vid=libraryVideo;LinearLayout item=card(libraryRows,0xffffffff);LinearLayout head=row();head.setGravity(Gravity.CENTER_VERTICAL);item.addView(head);StudioIconView mark=new StudioIconView(vid?"video":pic?"image":"text",tintFor(item));mark.setBackground(round(softTint(tintFor(item)),10,0));mark.setPadding(dp(8),dp(8),dp(8),dp(8));head.addView(mark,new LinearLayout.LayoutParams(dp(40),dp(40)));LinearLayout info=column();info.setPadding(dp(10),0,0,0);head.addView(info,new LinearLayout.LayoutParams(0,-2,1));TextView name=title(info,shortModel(id),16);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);caption(info,desc);TextView fullId=caption(item,id);fullId.setMaxLines(2);fullId.setEllipsize(android.text.TextUtils.TruncateAt.END);studioGap(item,8);
        if(driveSaved(id))caption(item,"Driveバックアップ · "+getPreferences(0).getString(driveKey(id),"")+"（接続時に確認）");
        if(pic&&hasSavedCheckpoint(id))caption(item,"端末 / ファイル選択による保存済み");if(driveSaved(id)||hasSavedCheckpoint(id))button(item,"取得元："+sourceLabel(id)+"　⌄",v->chooseModelSource(id));
        LinearLayout actions=row();item.addView(actions);Button choose=button(actions,"使う",v->{if(workspaceLocked()){toast("処理完了後にモデルを変更できます");return;}if(vid){useVideoModel(id);openVideo();return;}if(pic&&!hasSavedCheckpoint(id)&&!driveSaved(id))startImageGuide(id);else{addModel(id,pic);openMode(pic);selectModel(id);}});accent(choose,tintFor(item));setStudioButtonIcon(choose,"check");choose.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1.25f));
        Button cloud=button(actions,driveSaved(id)?"Driveを確認・更新":"Driveへ保存",v->saveDriveModel(id,pic,vid));cloud.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));if(ggufModel(id)){cloud.setVisibility(View.GONE);caption(item,"GGUF · Hugging Faceから取得");}else{cloud.setText(driveSaved(id)?"Drive更新":"Drive保存");setStudioButtonIcon(cloud,"download");}
        if(pic&&!ggufModel(id)){Button local=button(item,hasSavedCheckpoint(id)?"端末ファイル管理":"端末に保存",v->checkpointMenu(id));setStudioButtonIcon(local,"download");studioGap(item,3);}spaceRowChildren(actions);
    }
    private void refreshSourceButtons(){if(modelSourceButton!=null)modelSourceButton.setText("取得元："+sourceLabel(model.getText().toString().trim())+"　⌄");if(videoModelSourceButton!=null)videoModelSourceButton.setText("取得元："+sourceLabel(videoModel)+"　⌄");}
    private void chooseModelSource(String id){
        if(workspaceLocked()||!validModel(id))return;
        ArrayList<String> values=new ArrayList<>(),names=new ArrayList<>();
        values.add("web");names.add("Hugging Face（推奨・通常生成）");
        if(driveSaved(id)){values.add("drive");names.add("Driveの保存済みモデル（低速の場合あり）");}
        if(hasSavedCheckpoint(id)){values.add("local");names.add("端末の登録済みファイル（転送が必要）");}
        new StudioDialogBuilder(this).setTitle("モデルの取得元").setSingleChoiceItems(names.toArray(new String[0]),values.indexOf(modelSource(id)),(d,i)->{
            getPreferences(0).edit().putString("modelSource.v2."+id,values.get(i)).apply();refreshSourceButtons();if("library".equals(currentPage))renderLibrary();d.dismiss();
        }).setNegativeButton("取消",null).show();
    }
    private void connectMountedDrive(){
        if(workspaceLocked()){toast("処理完了後に接続してください");return;}
        if(runtime.equals(driveReadyRuntime)&&!runtime.isEmpty()){toast("このランタイムはDriveに接続済みです");return;}
        if(token.isEmpty()||runtime.isEmpty()||uncertain){toast("GPU画面でログイン・ランタイム起動を先に行ってください");showPage("runtime");return;}
        new StudioDialogBuilder(this).setTitle("Google Driveに接続").setMessage("GoogleのColab用認可画面で許可します。ランタイム内のコードからDrive全体にアクセスできるようになります。Colab Studioはモデル用フォルダだけを使用します。接続中はCUを消費します。").setNegativeButton("取消",null).setPositiveButton("接続",(d,w)->execute("# STUDIO_MOUNT\nfrom google.colab import drive\nimport os\ndrive.mount('/content/drive')\nassert os.path.isdir('/content/drive/MyDrive') or os.path.isdir('/content/drive/My Drive'), 'Drive mount not confirmed'\nstudio_result={'kind':'storage','action':'mount'}\n",true)).show();
    }
    private void connectModelDrive(){authorizeDrive(null);}
    private void authorizeDrive(Runnable after){
        if(workspaceLocked()){toast("処理完了後に操作してください");return;}
        if(directDriveReady()){if(after!=null)after.run();else toast("Drive API 接続済み");return;}
        new StudioDialogBuilder(this).setTitle("Google Drive APIに接続").setMessage("Colab Studioが作成したファイルだけにアクセスする権限を追加します。保存・復元時のみ、短時間有効なDrive専用アクセストークンをあなたのColabランタイムへ送ります。トークンは端末の保存データや生成ログには記録しません。Google認可はGPUを使いません。").setNegativeButton("取消",null).setPositiveButton("認可",(d,w)->{
            authPending=true;driveAfterAuth=after;update();storageMessage("Drive認可中…");
            try{
                AuthorizationRequest req=AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(DRIVE_SCOPE))).setOptOutIncludingGrantedScopes(true).build();
                Identity.getAuthorizationClient(this).authorize(req).addOnSuccessListener(r->{
                    if(r.hasResolution()){try{startIntentSenderForResult(r.getPendingIntent().getIntentSender(),102,null,0,0,0);}catch(Exception e){driveAuthError("認可画面を開けません");}}
                    else acceptDrive(r);
                }).addOnFailureListener(e->driveAuthError("Google認可失敗："+authCode(e)));
            }catch(Exception e){driveAuthError("認可開始失敗："+authCode(e));}
        }).show();
    }
    private void driveAuthError(String message){ui(()->{authPending=false;driveAfterAuth=null;driveAccess="";driveAccessAt=0;storageMessage(message);note("Drive API: "+message);update();toast(message);});}
    private void acceptDrive(AuthorizationResult result){
        String access=result.getAccessToken();if(access==null||access.isEmpty()){driveAuthError("Driveアクセストークンがありません");return;}
        catalog.execute(()->{
            try{
                // Inspect actual token scopes, not only the account's cumulative grants.
                HttpUrl info=HttpUrl.get("https://oauth2.googleapis.com/tokeninfo").newBuilder().addQueryParameter("access_token",access).build();
                JSONObject details;
                try(Response response=http.newCall(new Request.Builder().url(info).build()).execute()){
                    if(!response.isSuccessful()||response.body()==null)throw new IOException("Driveトークンの権限確認に失敗");
                    details=new JSONObject(response.body().string());
                }
                Set<String> scopes=new HashSet<>(Arrays.asList(details.optString("scope").split("\\s+")));
                if(!scopes.contains(DRIVE_SCOPE))throw new IOException("Drive.fileの権限がありません");
                scopes.removeAll(Arrays.asList(DRIVE_SCOPE,"openid","email","profile",EMAIL_SCOPE,"https://www.googleapis.com/auth/userinfo.profile",""));
                if(!scopes.isEmpty())throw new IOException("Drive専用でないトークンが返りました。安全のため接続を中止しました");
                HttpUrl url=HttpUrl.get("https://www.googleapis.com/drive/v3/files").newBuilder().addQueryParameter("q","trashed=false").addQueryParameter("fields","files(id)").addQueryParameter("pageSize","1").build();
                try(Response response=http.newCall(new Request.Builder().url(url).header("Authorization","Bearer "+access).build()).execute()){
                    if(!response.isSuccessful()){
                        if(response.code()==403)throw new IOException("Drive API HTTP 403：Google CloudのDrive API有効化・認可設定を確認してください");
                        throw new IOException("Drive API HTTP "+response.code());
                    }
                }
                long seconds=details.optLong("expires_in",3600);if(seconds<120)throw new IOException("Drive認可の有効期限が短すぎます。再認可してください");
                long age=Math.max(0,3600-seconds)*1000;
                ui(()->{if(isDestroyed())return;driveAccess=access;driveAccessAt=SystemClock.elapsedRealtime()-Math.max(0,age-10*60000);authPending=false;Runnable next=driveAfterAuth;driveAfterAuth=null;storageMessage("Drive API 接続済み · GPU不要で認可完了");note("Drive API認可・接続確認成功");update();if("library".equals(currentPage))renderLibrary();if(next!=null)next.run();});
            }catch(Exception e){driveAuthError(e instanceof IOException&&e.getMessage()!=null&&e.getMessage().startsWith("Drive")?e.getMessage():"Drive API 接続確認失敗："+e.getClass().getSimpleName());}
        });
    }
    private void saveDriveModel(String id,boolean pic,boolean vid){
        if(workspaceLocked()){toast("処理完了後に操作してください");return;}
        if(!validModel(id))return;
        if(!directDriveReady()){authorizeDrive(()->saveDriveModel(id,pic,vid));return;}
        if(token.isEmpty()||runtime.isEmpty()||uncertain){toast("Drive認可済み。GPU画面からランタイムを起動し、もう一度保存を押してください");showPage("runtime");return;}
        new StudioDialogBuilder(this).setTitle("Driveへモデルを保存").setMessage(shortModel(id)+"\nColabから直接ダウンロードし、Google Driveの Colab Studio Models に保存します。数GB〜数十GBになる場合があり、処理中はCUを消費します。完了済みファイルは再試行時に再利用します。").setNegativeButton("取消",null).setPositiveButton("保存",(d,w)->{
            if(!directDriveReady()||workspaceLocked())return;
            if(!vid)addModel(id,pic);
            String code="# STUDIO_CACHE_API\nimport base64\nstudio_cache_id="+pythonText(id)+"\nstudio_cache_kind='"+(pic?"image":vid?"video":"text")+"'\n"+driveApiCode(true);
            execute(code,true);
        }).show();
    }
    private String driveApiCode(boolean save){return "import os,json,hashlib,re,io,getpass,tempfile\nfrom google.oauth2.credentials import Credentials\nfrom googleapiclient.discovery import build\nfrom googleapiclient.http import MediaFileUpload,MediaIoBaseUpload,MediaIoBaseDownload\nfrom googleapiclient.errors import HttpError\ndef studio_drive_api():\n    access=getpass.getpass('STUDIO_DRIVE_ACCESS')\n    if not access: raise RuntimeError('Drive authorization missing')\n    try: return build('drive','v3',credentials=Credentials(token=access),cache_discovery=False)\n    finally: del access\ndef studio_drive_error(error):\n    if isinstance(error,HttpError):\n        code=int(error.resp.status)\n        if code==401: return 'Drive API HTTP 401: reconnect Drive and retry; completed files are retained'\n        if code==403: return 'Drive API HTTP 403: check Drive API, permissions, storage or quota'\n        return 'Drive API HTTP '+str(code)\n    return str(error) if isinstance(error,(ValueError,FileNotFoundError)) else 'Drive transfer failed: '+type(error).__name__\ndef studio_list(service,query):\n    result=[];page=None\n    while True:\n        response=service.files().list(q=query,spaces='drive',fields='nextPageToken,files(id,name,size,appProperties,mimeType)',pageSize=100,pageToken=page).execute(num_retries=2)\n        result.extend(response.get('files',[]));page=response.get('nextPageToken')\n        if not page: return result\ndef studio_folder(service,key,name,parent=None,create=False):\n    q=\"trashed=false and mimeType='application/vnd.google-apps.folder' and appProperties has { key='studioFolder' and value='\"+key+\"' }\"\n    if parent: q+=\" and '\"+parent+\"' in parents\"\n    rows=studio_list(service,q)\n    if rows: return rows[0]['id']\n    if not create: return None\n    body={'name':name,'mimeType':'application/vnd.google-apps.folder','appProperties':{'studioFolder':key}}\n    if parent: body['parents']=[parent]\n    return service.files().create(body=body,fields='id').execute()['id']\ndef studio_safe_path(name):\n    return isinstance(name,str) and name and not name.startswith('/') and '\\\\' not in name and all(p not in ('','.','..') for p in name.split('/'))\ndef studio_model_folder(service,model,create=False):\n    root=studio_folder(service,'models-v1','Colab Studio Models',create=create)\n    if not root: return None\n    key=hashlib.sha256(model.encode()).hexdigest()\n    return studio_folder(service,key,model.replace('/','__').replace('::','__')[:150],root,create)\ndef studio_children(service,folder):\n    return studio_list(service,\"trashed=false and '\"+folder+\"' in parents\")\ndef studio_get_manifest(service,rows,model):\n    for item in rows:\n        if item.get('appProperties',{}).get('studioRole')!='manifest': continue\n        if int(item.get('size',0))>2*1024*1024: continue\n        try:\n            info=json.loads(service.files().get_media(fileId=item['id']).execute(num_retries=2))\n            if info.get('id')!=model or not re.fullmatch('[a-fA-F0-9]{40,64}',info.get('revision','')) or not info.get('files'): continue\n            by_id={x['id']:x for x in rows}\n            if all(studio_safe_path(n) and isinstance(v.get('size'),int) and v['size']>0 and v['id'] in by_id and int(by_id[v['id']].get('size',-1))==v['size'] and by_id[v['id']].get('appProperties',{}).get('studioFile')==hashlib.sha256((info['revision']+'\\n'+n).encode()).hexdigest() for n,v in info['files'].items()): return info\n        except (ValueError,KeyError,TypeError): continue\n    return None\ndef studio_drive_close(service):\n    if service is not None:\n        try: service.close()\n        except Exception: pass\n"+(save?"from huggingface_hub import HfApi,hf_hub_download\ndef studio_api_save(service,model,kind):\n    folder=studio_model_folder(service,model,True)\n    rows=studio_children(service,folder)\n    old=studio_get_manifest(service,rows,model)\n    if old:\n        print('Drive API: completed model verified',flush=True)\n        return sum(v['size'] for v in old['files'].values())\n    repo,_,selected=model.partition('::')\n    meta=HfApi().model_info(repo,token=False,files_metadata=True)\n    if meta.private or meta.gated: raise ValueError('Private or gated repositories are not supported')\n    revision=meta.sha\n    if not re.fullmatch('[a-fA-F0-9]{40,64}',revision or ''): raise ValueError('Model revision not confirmed')\n    names=[s.rfilename for s in meta.siblings if studio_safe_path(s.rfilename)]\n    if selected:\n        if selected not in names or not selected.endswith('.safetensors'): raise ValueError('Checkpoint not found')\n        wanted=[selected]\n    elif kind=='image' and 'model_index.json' not in names:\n        wanted=[n for n in names if '/' not in n and n.endswith('.safetensors') and not any(x in n.lower() for x in ('lora','adapter','refiner','vae','-of-'))]\n        if len(wanted)!=1: raise ValueError('Select a full safetensors checkpoint in the model library')\n    else:\n        wanted=[n for n in names if n.lower().endswith(('.safetensors','.json','.txt','.model','.spm','.tiktoken','.vocab','.merges','.bpe','.jinja')) and not n.startswith(('.git','examples/','assets/'))]\n        if not any(n.endswith('.safetensors') for n in wanted): raise ValueError('No supported safetensors weights')\n    sizes={s.rfilename:s.size for s in meta.siblings}\n    total=sum(sizes.get(n) or 0 for n in wanted)\n    print('STUDIO_STAGE:モデル保存準備 · '+str(round(total/1e9,2))+' GB',flush=True)\n    records={};done=0\n    existing={x.get('appProperties',{}).get('studioFile'):x for x in rows}\n    for n in wanted:\n        key=hashlib.sha256((revision+'\\n'+n).encode()).hexdigest()\n        previous=existing.get(key);expected=sizes.get(n)\n        if previous and expected and int(previous.get('size',-1))==expected:\n            records[n]={'id':previous['id'],'size':expected};done+=expected;continue\n        print('STUDIO_STAGE:HFから取得 · '+os.path.basename(n),flush=True)\n        src=hf_hub_download(repo,filename=n,revision=revision,token=False)\n        size=os.path.getsize(src)\n        if size<=0 or expected not in (None,size): raise ValueError('Source size mismatch: '+n)\n        body={'name':key[:12]+'_'+os.path.basename(n),'parents':[folder],'appProperties':{'studioFile':key}}\n        media=MediaFileUpload(src,mimetype='application/octet-stream',chunksize=16*1024*1024,resumable=True)\n        req=service.files().create(body=body,media_body=media,fields='id,size')\n        response=None;last=-1\n        while response is None:\n            progress,response=req.next_chunk(num_retries=3)\n            if progress:\n                pct=int(progress.progress()*100)\n                if pct//5!=last:\n                    last=pct//5\n                    print('STUDIO_STAGE:Driveへ保存 '+str(round((done+progress.resumable_progress)/1e9,2))+' / '+str(round(total/1e9,2))+' GB',flush=True)\n        if int(response.get('size',-1))!=size: raise ValueError('Drive upload size mismatch')\n        records[n]={'id':response['id'],'size':size};done+=size\n    data=json.dumps({'id':model,'revision':revision,'files':records}).encode()\n    body={'name':'studio-manifest.json','parents':[folder],'appProperties':{'studioRole':'manifest'}}\n    service.files().create(body=body,media_body=MediaIoBaseUpload(io.BytesIO(data),mimetype='application/json',resumable=False),fields='id').execute()\n    if not studio_get_manifest(service,studio_children(service,folder),model): raise ValueError('Drive manifest verification failed')\n    return done\ndef studio_api_save_task():\n    service=None\n    try:\n        service=studio_drive_api()\n        size=studio_api_save(service,studio_cache_id,studio_cache_kind)\n        return {'kind':'storage','action':'cache','backend':'api','id':studio_cache_id,'size':size}\n    except Exception as e:\n        raise RuntimeError(studio_drive_error(e)) from None\n    finally: studio_drive_close(service)\nstudio_result=studio_api_save_task()\n":"def studio_api_restore(service,model):\n    folder=studio_model_folder(service,model)\n    if not folder: raise FileNotFoundError('Drive model folder missing; save the model again')\n    info=studio_get_manifest(service,studio_children(service,folder),model)\n    if not info: raise ValueError('Drive model incomplete; save the model again')\n    target=os.path.join('/content/studio-model-cache',hashlib.sha256(model.encode()).hexdigest(),info['revision'])\n    os.makedirs(target,exist_ok=True)\n    total=sum(v['size'] for v in info['files'].values());done=0\n    import time\n    from huggingface_hub import try_to_load_from_cache\n    repo,_,_=model.partition('::')\n    for n,item in info['files'].items():\n        dest=os.path.join(target,n);size=item['size']\n        if not os.path.isfile(dest) or os.path.getsize(dest)!=size:\n            os.makedirs(os.path.dirname(dest),exist_ok=True)\n            cached=try_to_load_from_cache(repo,n,revision=info['revision'])\n            if isinstance(cached,str) and os.path.isfile(cached) and os.path.getsize(cached)==size:\n                import shutil\n                shutil.copyfile(cached,dest+'.part');os.replace(dest+'.part',dest)\n                print('Colab内のHFキャッシュを再利用: '+n,flush=True)\n                done+=size;continue\n            transfer_start=time.monotonic()\n            try:\n                with open(dest+'.part','wb') as stream:\n                    downloader=MediaIoBaseDownload(stream,service.files().get_media(fileId=item['id']),chunksize=64*1024*1024)\n                    finished=False;last=-1\n                    while not finished:\n                        progress,finished=downloader.next_chunk(num_retries=3)\n                        if progress and int(progress.progress()*20)!=last:\n                            last=int(progress.progress()*20)\n                            print('STUDIO_STAGE:Driveから取得 '+str(round((done+progress.resumable_progress)/1e9,2))+' / '+str(round(total/1e9,2))+' GB · '+str(round(progress.resumable_progress/max(0.01,time.monotonic()-transfer_start)/1e6,1))+' MB/s',flush=True)\n                if os.path.getsize(dest+'.part')!=size: raise ValueError('Drive download size mismatch')\n                os.replace(dest+'.part',dest)\n            finally:\n                if os.path.exists(dest+'.part'): os.remove(dest+'.part')\n        done+=size\n    return target\ndef studio_api_restore_task(model):\n    service=None\n    try:\n        service=studio_drive_api()\n        return studio_api_restore(service,model)\n    except Exception as e:\n        raise RuntimeError(studio_drive_error(e)) from None\n    finally: studio_drive_close(service)\nstudio_cached_path=studio_api_restore_task(studio_requested_model)\n");}
    private void sendDriveAccess(WebSocket ws,JSONObject msg,String access)throws Exception{sendSecretInput(ws,msg,access,"STUDIO_DRIVE_ACCESS");}
    private void sendSecretInput(WebSocket ws,JSONObject msg,String access,String expectedPrompt)throws Exception{
        JSONObject content=msg.optJSONObject("content");
        if(content==null||!expectedPrompt.equals(content.optString("prompt").trim())||!content.optBoolean("password",false))return;
        JSONObject reply=obj("header",obj("msg_id",UUID.randomUUID().toString(),"username","studio","session",session,"msg_type","input_reply","version","5.3"),"parent_header",msg.getJSONObject("header"),"metadata",obj(),"content",obj("value",access),"channel","stdin","buffers",new JSONArray());
        if(!ws.send(reply.toString()))throw new IOException("認可情報を送信できません");
    }
    private String driveCacheSaveCode(){return "import os,json,hashlib,shutil\ndef studio_drive_root():\n    for name in ('MyDrive','My Drive'):\n        root=os.path.join('/content/drive',name)\n        if os.path.isdir(root):\n            return os.path.join(root,'Colab Studio','models')\n    return None\ndef studio_cache_key(model):\n    return hashlib.sha256(model.encode('utf-8')).hexdigest()\ndef studio_safe_file(name):\n    return isinstance(name,str) and name and not name.startswith('/') and '\\\\' not in name and all(x not in ('','.','..') for x in name.split('/'))\ndef studio_manifest(folder,model):\n    try:\n        with open(os.path.join(folder,'studio-manifest.json'),encoding='utf-8') as stream: info=json.load(stream)\n        if info['id']!=model or not info['files']: return None\n        for name,size in info['files'].items():\n            if not studio_safe_file(name) or not isinstance(size,int) or size<=0 or os.path.getsize(os.path.join(folder,name))!=size: return None\n        return info\n    except (OSError,ValueError,KeyError,TypeError):\n        return None\nfrom huggingface_hub import HfApi,snapshot_download\ndef studio_save_model(model,kind):\n    root=studio_drive_root()\n    if not root: raise RuntimeError('Google Drive is not mounted')\n    folder=os.path.join(root,studio_cache_key(model))\n    info=studio_manifest(folder,model)\n    if info:\n        print('Drive cache verified',flush=True)\n        return sum(info['files'].values())\n    repo,_,selected=model.partition('::')\n    api=HfApi()\n    meta=api.model_info(repo,token=False,files_metadata=True)\n    if meta.private or meta.gated: raise ValueError('Private or gated repositories are not supported')\n    revision=meta.sha\n    names=[s.rfilename for s in meta.siblings if studio_safe_file(s.rfilename)]\n    if selected:\n        if selected not in names or not selected.endswith('.safetensors'): raise ValueError('Checkpoint not found')\n        wanted=[selected]\n    elif kind=='image' and 'model_index.json' not in names:\n        candidates=[n for n in names if '/' not in n and n.endswith('.safetensors') and not any(x in n.lower() for x in ('lora','adapter','refiner','vae','-of-'))]\n        if len(candidates)!=1: raise ValueError('Select one full checkpoint in the library')\n        wanted=candidates\n    else:\n        wanted=[n for n in names if n.lower().endswith(('.safetensors','.json','.txt','.model','.spm','.tiktoken','.vocab','.merges','.bpe','.jinja')) and not n.startswith(('.git','examples/','assets/'))]\n        if not any(n.endswith('.safetensors') for n in wanted): raise ValueError('No supported safetensors weights')\n    sizes={s.rfilename:s.size for s in meta.siblings}\n    total=sum(sizes.get(n) or 0 for n in wanted)\n    print('STUDIO_STAGE:モデル取得中 · '+str(round(total/1e9,2))+' GB',flush=True)\n    snap=snapshot_download(repo,revision=revision,allow_patterns=wanted,token=False)\n    os.makedirs(folder,exist_ok=True)\n    manifest_path=os.path.join(folder,'studio-manifest.json')\n    if os.path.exists(manifest_path): os.remove(manifest_path)\n    records={};copied=0\n    for n in wanted:\n        src=os.path.join(snap,n);dest=os.path.join(folder,n)\n        size=os.path.getsize(src)\n        if size<=0 or sizes.get(n) not in (None,size): raise IOError('Source file size mismatch: '+n)\n        os.makedirs(os.path.dirname(dest),exist_ok=True)\n        if not os.path.isfile(dest) or os.path.getsize(dest)!=size:\n            print('STUDIO_STAGE:Driveへ保存 '+str(round(copied/1e9,2))+' / '+str(round(total/1e9,2))+' GB',flush=True)\n            shutil.copyfile(src,dest+'.part')\n            if os.path.getsize(dest+'.part')!=size: raise IOError('Drive copy incomplete')\n            os.replace(dest+'.part',dest)\n        records[n]=size;copied+=size\n    with open(manifest_path+'.part','w',encoding='utf-8') as stream: json.dump({'id':model,'revision':revision,'files':records},stream)\n    os.replace(manifest_path+'.part',manifest_path)\n    if not studio_manifest(folder,model): raise IOError('Drive cache verification failed')\n    return copied\nstudio_cache_size=studio_save_model(studio_cache_id,studio_cache_kind)\nstudio_result={'kind':'storage','action':'cache','id':studio_cache_id,'size':studio_cache_size}\n";}
    private String driveCacheReadCode(){return "import os,json,hashlib,shutil\ndef studio_drive_root():\n    for name in ('MyDrive','My Drive'):\n        root=os.path.join('/content/drive',name)\n        if os.path.isdir(root):\n            return os.path.join(root,'Colab Studio','models')\n    return None\ndef studio_cache_key(model):\n    return hashlib.sha256(model.encode('utf-8')).hexdigest()\ndef studio_safe_file(name):\n    return isinstance(name,str) and name and not name.startswith('/') and '\\\\' not in name and all(x not in ('','.','..') for x in name.split('/'))\ndef studio_manifest(folder,model):\n    try:\n        with open(os.path.join(folder,'studio-manifest.json'),encoding='utf-8') as stream: info=json.load(stream)\n        if info['id']!=model or not info['files']: return None\n        for name,size in info['files'].items():\n            if not studio_safe_file(name) or not isinstance(size,int) or size<=0 or os.path.getsize(os.path.join(folder,name))!=size: return None\n        return info\n    except (OSError,ValueError,KeyError,TypeError):\n        return None\ndef studio_restore_model(model):\n    root=studio_drive_root()\n    if not root: return ''\n    source=os.path.join(root,studio_cache_key(model))\n    if not os.path.exists(os.path.join(source,'studio-manifest.json')): return ''\n    info=studio_manifest(source,model)\n    if not info: raise IOError('Drive model cache is incomplete; save it again')\n    target=os.path.join('/content/studio-model-cache',studio_cache_key(model),info['revision'])\n    os.makedirs(target,exist_ok=True)\n    total=sum(info['files'].values());done=0\n    for n,size in info['files'].items():\n        dest=os.path.join(target,n)\n        if not os.path.isfile(dest) or os.path.getsize(dest)!=size:\n            print('STUDIO_STAGE:Driveからモデル取得 '+str(round(done/1e9,2))+' / '+str(round(total/1e9,2))+' GB',flush=True)\n            os.makedirs(os.path.dirname(dest),exist_ok=True)\n            shutil.copyfile(os.path.join(source,n),dest+'.part')\n            if os.path.getsize(dest+'.part')!=size: raise IOError('Drive copy incomplete')\n            os.replace(dest+'.part',dest)\n        done+=size\n    print('Drive cache ready: '+str(round(total/1e9,2))+' GB',flush=True)\n    return target\nstudio_cached_path=studio_restore_model(studio_requested_model) if studio_requested_model else ''\n";}
    private String driveEndpoint(String target,JSONObject conn)throws Exception{
        String endpoint=conn.optString("endpoint");
        if(endpoint.isEmpty()&&isSession(target))endpoint=lookupSession(target).optString("endpoint");
        if(!isSession(target)){try{JSONObject list=tunnel(HttpUrl.get("https://colab.research.google.com/tun/m/assignments"),"GET",null);JSONArray arr=list.optJSONArray("assignments");if(arr!=null)for(int i=0;i<arr.length();i++){JSONObject row=arr.optJSONObject(i),p=row==null?null:row.optJSONObject("runtimeProxyInfo");if(p!=null&&conn.optString("url").equals(p.optString("url"))&&!row.optString("endpoint").isEmpty()){endpoint=row.optString("endpoint");break;}}}catch(Exception ignored){}}
        if(!endpoint.matches("[A-Za-z0-9_.-]{1,200}"))throw new IOException("Drive認可用のランタイムIDが確認できません");
        return endpoint;
    }
    private HttpUrl drivePropagationUrl(String endpoint,boolean dry){
        return HttpUrl.get("https://colab.research.google.com/tun/m/credentials-propagation/").newBuilder().addPathSegment(endpoint).addQueryParameter("authuser","0").addQueryParameter("authtype","dfs_ephemeral").addQueryParameter("version","2").addQueryParameter("dryrun",dry?"true":"false").addQueryParameter("propagate","true").addQueryParameter("record","false").build();
    }
    private JSONObject drivePropagationPost(String endpoint,boolean dry,String xsrf)throws Exception{
        RequestBody body=new MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file_id","empty.ipynb").build();
        Request req=new Request.Builder().url(drivePropagationUrl(endpoint,dry)).header("Authorization","Bearer "+token).header("X-Colab-Client-Agent","colab-cli").header("X-Goog-Colab-Token",xsrf).post(body).build();
        try(Response res=http.newCall(req).execute()){
            if(res.body()==null)throw new IOException("Drive認可 HTTP "+res.code());
            String raw=res.body().string().trim();if(raw.startsWith(")]}'")){int nl=raw.indexOf('\n');raw=nl>=0?raw.substring(nl+1).trim():raw.substring(4).trim();}
            try{JSONObject result=new JSONObject(raw);result.put("_httpStatus",res.code());return result;}catch(Exception e){throw new IOException("Drive認可 HTTP "+res.code());}
        }
    }
    private void sendDriveReply(WebSocket ws,JSONObject msg){
        try{
            JSONObject metadata=msg.optJSONObject("metadata");if(metadata==null)return;
            Object messageId=metadata.opt("colab_msg_id");if(messageId==null)return;
            JSONObject reply=obj("header",obj("msg_id",UUID.randomUUID().toString(),"username","studio","session",session,"msg_type","input_reply","version","5.3"),"parent_header",msg.optJSONObject("header"),"metadata",obj(),"content",obj("value",obj("type","colab_reply","colab_msg_id",messageId)),"channel","stdin","buffers",new JSONArray());
            ws.send(reply.toString());
        }catch(Exception ignored){}finally{driveAuthInProgress=false;}
    }
    private void handleDriveRequest(long gen,String target,JSONObject conn,WebSocket ws,JSONObject msg){
        JSONObject content=msg.optJSONObject("content"),request=content==null?null:content.optJSONObject("request");
        if(request==null||!"dfs_ephemeral".equals(request.optString("authType")))return;
        if(driveAuthInProgress)return;driveAuthInProgress=true;
        catalog.execute(()->{
            try{
                String endpoint=driveEndpoint(target,conn);
                JSONObject prep=tunnel(drivePropagationUrl(endpoint,true),"GET",null);
                String xsrf=prep.optString("token");if(xsrf.isEmpty())throw new IOException("Drive認可トークンがありません");
                JSONObject response=drivePropagationPost(endpoint,true,xsrf);
                String uri=response.optString("unauthorized_redirect_uri");
                if(response.optBoolean("success")){completeDrivePropagation(gen,endpoint,xsrf,ws,msg);return;}
                if(uri.isEmpty())throw new IOException("Drive認可 HTTP "+response.optInt("_httpStatus")+" · Googleアカウントを確認");
                android.net.Uri parsed=android.net.Uri.parse(uri);String host=parsed.getHost();
                if(!"https".equals(parsed.getScheme())||host==null||!(host.equals("accounts.google.com")||host.equals("colab.research.google.com")||host.equals("drive.google.com")))throw new IOException("想定外のDrive認可URL");
                ui(()->{
                    if(!active(gen)){driveAuthInProgress=false;return;}
                    state("Google Driveの認可が必要です");
                    AlertDialog d=new StudioDialogBuilder(this).setTitle("Google Driveのアクセスを許可").setMessage("Colabにログインしたのと同じGoogleアカウントを選び、Googleの画面で許可してください。完了後ここに戻り「許可済み」を押してください。").setNeutralButton("Google認可を開く",null).setNegativeButton("取消",(dialog,w)->sendDriveReply(ws,msg)).setPositiveButton("許可済み",(dialog,w)->catalog.execute(()->completeDrivePropagation(gen,endpoint,xsrf,ws,msg))).create();
                    d.setOnCancelListener(dialog->sendDriveReply(ws,msg));d.show();
                    d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{try{startActivity(new Intent(Intent.ACTION_VIEW,parsed));}catch(Exception e){toast("Google認可画面を開けませんでした");}});
                });
            }catch(Exception e){note("Drive接続失敗: "+e.getClass().getSimpleName()+" "+String.valueOf(e.getMessage()));sendDriveReply(ws,msg);}
        });
    }
    private void completeDrivePropagation(long gen,String endpoint,String xsrf,WebSocket ws,JSONObject msg){
        try{if(!active(gen))return;JSONObject r=drivePropagationPost(endpoint,false,xsrf);if(r.optInt("_httpStatus")!=200||r.has("success")&&!r.optBoolean("success"))throw new IOException("Drive認可 HTTP "+r.optInt("_httpStatus"));note("Drive認可処理完了");}
        catch(Exception e){note("Drive認可失敗: "+String.valueOf(e.getMessage()));}
        finally{sendDriveReply(ws,msg);}
    }
    private String checkpointKey(String id){return "checkpoint.v1."+id;}
    private boolean hasSavedCheckpoint(String id){return !getPreferences(0).getString(checkpointKey(id),"").isEmpty();}
    private void storageMessage(String message){ui(()->{if(!isDestroyed()&&storageStatus!=null)storageStatus.setText(message);});}
    private String sizeLabel(long n){return String.format(Locale.US,"%.2f GB",n/1000000000d);}
    private void checkpointMenu(String id){
        if(storageBusy||busy||executing||authPending||gpuDialog){toast("処理完了後に操作してください");return;}
        if(!runtime.isEmpty()){toast("CU節約のためGPUを解放してから保存・登録してください");return;}
        ArrayList<String> choices=new ArrayList<>(Arrays.asList("Hugging Faceから保存","既存のsafetensorsを登録"));
        if(hasSavedCheckpoint(id))choices.add("保存ファイルの登録を解除");
        new StudioDialogBuilder(this).setTitle(shortModel(id)).setItems(choices.toArray(new String[0]),(d,i)->{
            if(i==0)prepareCheckpointSave(id);
            else if(i==1){
                pendingStorageId=id;pendingStorageUrl="";pendingStorageName="";
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try{startActivityForResult(intent,OPEN_CHECKPOINT);}catch(Exception e){toast("ファイル選択を開けませんでした");}
            }else{
                getPreferences(0).edit().remove(checkpointKey(id)).apply();
                uploadedKey="";uploadedPath="";uploadedRuntime="";renderLibrary();toast("登録を解除しました（保存ファイルは削除していません）");
            }
        }).setNegativeButton("取消",null).show();
    }
    private void prepareCheckpointSave(String id){
        storageBusy=true;update();storageMessage("保存可能なファイルを確認中…");
        catalog.execute(()->{
            try{
                String[] parts=id.split("::",2);String repo=parts[0];JSONObject info=request(new Request.Builder().url("https://huggingface.co/api/models/"+repo),"GET",null);
                if(info.optBoolean("private")||(!info.isNull("gated")&&info.has("gated")&&!"false".equals(info.optString("gated"))))throw new IOException("認証が必要なリポジトリはまだ保存できません");
                JSONArray siblings=info.optJSONArray("siblings");ArrayList<String> files=new ArrayList<>();boolean pipeline=false;
                if(siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject file=siblings.optJSONObject(i);if(file==null)continue;String name=file.optString("rfilename"),lower=name.toLowerCase(Locale.US);if(name.equals("model_index.json"))pipeline=true;if(lower.endsWith(".safetensors")&&!name.contains("/")&&!lower.contains("lora")&&!lower.contains("adapter")&&!lower.contains("refiner")&&!lower.contains("vae")&&!lower.contains("-of-"))files.add(name);}
                if(parts.length==2){files.clear();if(siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject file=siblings.optJSONObject(i);if(file!=null&&parts[1].equals(file.optString("rfilename")))files.add(parts[1]);}}
                else if(pipeline)throw new IOException("現在の保存機能は単体チェックポイント用です。複数ファイルのパイプラインは未対応です。");
                if(files.isEmpty())throw new IOException("保存可能な単体チェックポイントがありません");
                String rev=info.optString("sha","main");if(!rev.matches("[a-fA-F0-9]{40,64}"))rev="main";final String revision=rev;
                ui(()->{storageBusy=false;update();if(isDestroyed())return;String[] choices=files.toArray(new String[0]);
                    if(choices.length==1)openCheckpointDestination(id,repo,revision,choices[0]);
                    else new StudioDialogBuilder(this).setTitle("保存するチェックポイント").setItems(choices,(d,i)->openCheckpointDestination(repo+"::"+choices[i],repo,revision,choices[i])).setNegativeButton("取消",null).show();
                });
            }catch(Exception e){ui(()->{storageBusy=false;update();storageMessage("保存準備に失敗："+String.valueOf(e.getMessage()));});}
        });
    }
    private void openCheckpointDestination(String id,String repo,String revision,String filename){
        HttpUrl.Builder url=HttpUrl.get("https://huggingface.co/").newBuilder();
        for(String s:repo.split("/"))url.addPathSegment(s);
        url.addPathSegment("resolve").addPathSegment(revision);for(String s:filename.split("/"))url.addPathSegment(s);
        pendingStorageId=id;pendingStorageUrl=url.build().toString();pendingStorageName=filename.substring(filename.lastIndexOf('/')+1);
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,pendingStorageName).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(intent,SAVE_CHECKPOINT);}catch(Exception e){toast("保存先を開けませんでした");}
    }
    private String documentName(android.net.Uri uri){
        try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst())return cursor.getString(0);}catch(Exception ignored){}
        return "";
    }
    private long documentSize(android.net.Uri uri){
        try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.SIZE},null,null,null)){if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))return cursor.getLong(0);}catch(Exception ignored){}
        return -1;
    }
    private void registerCheckpoint(String id,android.net.Uri uri,long size,String filename)throws Exception{
        if(!validModel(id)||!"content".equals(uri.getScheme()))throw new IOException("ファイルの指定が無効です");
        boolean readable=false;for(android.content.UriPermission permission:getContentResolver().getPersistedUriPermissions())if(uri.equals(permission.getUri())&&permission.isReadPermission()){readable=true;break;}
        if(!readable)throw new IOException("保存先から継続的な読み取り権限を取得できません。既存ファイルとして登録し直してください。");
        getPreferences(0).edit().putString(checkpointKey(id),obj("uri",uri.toString(),"size",size,"name",filename).toString()).apply();addModel(id,true);
        uploadedKey="";uploadedRuntime="";uploadedPath="";
    }
    private void handleCheckpointResult(int req,int res,Intent data){
        String id=pendingStorageId,url=pendingStorageUrl,name=pendingStorageName;pendingStorageId="";pendingStorageUrl="";pendingStorageName="";
        if(res!=RESULT_OK||data==null||data.getData()==null||!validModel(id))return;
        if(storageBusy||busy||executing||!runtime.isEmpty()){toast("GPUを解放してから操作してください");return;}
        android.net.Uri uri=data.getData();
        try{getContentResolver().takePersistableUriPermission(uri,data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));}catch(Exception ignored){}
        storageBusy=true;update();
        if(req==OPEN_CHECKPOINT){
            catalog.execute(()->{try{
                String filename=documentName(uri);if(filename==null||!filename.toLowerCase(Locale.US).endsWith(".safetensors"))throw new IOException("safetensorsファイルを選択してください");
                long n=documentSize(uri);if(n==0)throw new IOException("空のファイルです");registerCheckpoint(id,uri,n,filename);
                ui(()->{storageBusy=false;update();renderLibrary();storageMessage("登録済み："+filename);});
            }catch(Exception e){ui(()->{storageBusy=false;update();storageMessage("登録失敗："+String.valueOf(e.getMessage()));});}});
            return;
        }
        if(url.isEmpty()){storageBusy=false;update();return;}
        beginTransfer();storageMessage("モデルを保存中… GPU未使用");
        catalog.execute(()->{
            try{
                storageCall=downloadHttp.newCall(new Request.Builder().url(url).build());update();
                long total=0;
                try(Response response=storageCall.execute()){
                    if(!response.isSuccessful()||response.body()==null)throw new IOException("Hugging Face HTTP "+response.code());
                    long expected=response.body().contentLength(),last=0;
                    try(InputStream in=response.body().byteStream();OutputStream out=getContentResolver().openOutputStream(uri,"w")){
                        if(out==null)throw new IOException("保存先を開けません");
                        byte[] buffer=new byte[1024*1024];int n;while((n=in.read(buffer))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("保存中断");out.write(buffer,0,n);total+=n;if(SystemClock.elapsedRealtime()-last>=1000){last=SystemClock.elapsedRealtime();storageMessage("保存中 "+sizeLabel(total)+(expected>0?" / "+sizeLabel(expected)+" ("+(int)(100d*total/expected)+"%)":""));}}
                        out.flush();
                    }
                    if(total<=0||expected>=0&&total!=expected)throw new IOException("ダウンロードサイズが一致しません");
                }
                registerCheckpoint(id,uri,total,name);long bytes=total;
                ui(()->{storageBusy=false;stopTransfer();update();renderLibrary();storageMessage("保存済み："+name+" · "+sizeLabel(bytes));});
            }catch(Exception e){ui(()->{storageBusy=false;stopTransfer();update();storageMessage("保存失敗："+e.getClass().getSimpleName()+" · "+String.valueOf(e.getMessage())+"（途中ファイルは保存先で確認）");});}
            finally{storageCall=null;update();}
        });
    }
    private int readCheckpointChunk(InputStream in,byte[] data)throws IOException{
        int count=0;while(count<data.length){int n=in.read(data,count,data.length-count);if(n<0)break;if(n==0)continue;count+=n;}return count;
    }
    private String uploadSavedCheckpoint(long gen,String target,String id,JSONObject conn)throws Exception{
        String raw=getPreferences(0).getString(checkpointKey(id),"");if(raw.isEmpty())return "";
        JSONObject saved=new JSONObject(raw);android.net.Uri uri=android.net.Uri.parse(saved.getString("uri"));
        if(!"content".equals(uri.getScheme()))throw new IOException("保存ファイルURIが無効です");
        long expected=saved.optLong("size",-1);
        String key=raw;
        if(target.equals(uploadedRuntime)&&key.equals(uploadedKey)&&!uploadedPath.isEmpty())return uploadedPath;
        String name="studio-model-"+UUID.randomUUID()+".safetensors";String endpoint="/api/contents/"+name;
        state("保存モデルをColabへ転送中…");note("保存済みチェックポイントを転送開始: "+id);
        long total=0,last=0;int chunk=1;
        try(InputStream input=getContentResolver().openInputStream(uri)){
            if(input==null)throw new IOException("保存ファイルを開けません");
            try(PushbackInputStream in=new PushbackInputStream(input,1)){
                byte[] buf=new byte[2*1024*1024];while(true){
                    if(!active(gen))throw new IOException("転送中断");
                    int n=readCheckpointChunk(in,buf);if(n==0)throw new IOException("チェックポイントが空または途中です");
                    int next=in.read();boolean finalChunk=next==-1;if(!finalChunk)in.unread(next);
                    String encoded=android.util.Base64.encodeToString(buf,0,n,android.util.Base64.NO_WRAP);
                    JSONObject model=obj("type","file","format","base64","content",encoded);
                    if(chunk>1||!finalChunk)model.put("chunk",finalChunk?-1:chunk);
                    // Append requests must never be automatically replayed after an uncertain network failure.
                    Request req=proxy(conn,endpoint).put(RequestBody.create(model.toString(),JSON)).build();
                    try(Response response=chunkHttp.newCall(req).execute()){if(!response.isSuccessful())throw new IOException("Colabファイル転送 HTTP "+response.code());}
                    total+=n;chunk++;
                    if(SystemClock.elapsedRealtime()-last>=1000||finalChunk){last=SystemClock.elapsedRealtime();state("Colabへ転送 "+sizeLabel(total)+(expected>0?" / "+sizeLabel(expected):""));}
                    if(finalChunk)break;
                }
            }
            if(expected>0&&total!=expected)throw new IOException("保存ファイルのサイズが変化しました。登録し直してください。");
            JSONObject remote=request(proxy(conn,endpoint+"?content=0"),"GET",null);
            if(remote.has("size")&&!remote.isNull("size")&&remote.optLong("size",-1)!=total)throw new IOException("Colab側のファイルサイズが一致しません");
            if(!active(gen))throw new IOException("転送中断");
            uploadedRuntime=target;uploadedKey=key;uploadedPath=name;uploadedSize=total;note("保存モデル転送完了: "+sizeLabel(total));return name;
        }catch(Exception e){
            if(active(gen))try{request(proxy(conn,endpoint),"DELETE",null);}catch(Exception ignored){}
            throw new IOException("保存モデル転送失敗："+String.valueOf(e.getMessage())+"。登録解除で通常のHF取得に戻せます。",e);
        }
    }
    private static final String FLUX_PUP="black-forest-labs/flux-3-image-klein-pup";
    private boolean promptHelperRepo(String value){return FLUX_PUP.equalsIgnoreCase(value.split("::",2)[0]);}
    private boolean appleOnlyRepo(JSONObject info){String library=info.optString("library_name").toLowerCase(Locale.ROOT);if(library.equals("diffusers"))return false;if(Arrays.asList("mlx","mflux","mlx-lm","mlx-vlm").contains(library))return true;JSONArray tags=info.optJSONArray("tags");if(tags!=null)for(int n=0;n<tags.length();n++)if(Arrays.asList("mlx","mflux","mlx-lm","mlx-vlm").contains(tags.optString(n).toLowerCase(Locale.ROOT)))return true;return false;}
    private void guidePromptHelper(){new StudioDialogBuilder(this).setTitle("これは画像生成の補助モデルです").setMessage("PUPは入力したプロンプトを詳細な文章に展開する部品です。画像生成本体やText Encoderの代わりにはなりません。\n\nFLUX.3本体を選べば必要なPUPは公式構成から取得されます。").setPositiveButton("FLUX.3本体を選ぶ",(d,w)->startImageGuide("black-forest-labs/flux-3-image-klein")).setNeutralButton("Base版",(d,w)->startImageGuide("black-forest-labs/flux-3-image-klein-base")).setNegativeButton("閉じる",null).show();}
    private JSONObject guideInfo(String id)throws Exception{return request(hfRequest("https://huggingface.co/api/models/"+id),"GET",null);}
    private boolean guideHasIndex(JSONObject info){JSONArray a=info.optJSONArray("siblings");if(a!=null)for(int i=0;i<a.length();i++){JSONObject f=a.optJSONObject(i);if(f!=null&&Arrays.asList("model_index.json","modular_model_index.json").contains(f.optString("rfilename")))return true;}return false;}
    private boolean guideDenoiserFile(String path){String p=path.toLowerCase(Locale.ROOT);if(p.contains("mmproj"))return false;if(!p.endsWith(".safetensors")&&!p.endsWith(".gguf"))return false;if(p.contains("/")&&!p.startsWith("diffusion_models/")&&!p.startsWith("unet/")&&!p.startsWith("transformer/"))return false;return !p.contains("text_encoder")&&!p.contains("text-encoder")&&!p.contains("tokenizer")&&!p.contains("clip")&&!p.contains("qwen3")&&!p.contains("vae")&&!p.contains("lora")&&!p.contains("adapter")&&!p.contains("refiner")&&!p.contains("-of-")&&!p.contains("upsampler")&&!p.contains("pup");}

    // Repository metadata is more reliable than the title or the Text-to-Image task tag.
    private final Set<String> roleCheckedGgufs=new HashSet<>();
    private String guideGgufArchitecture(String id,JSONObject info){
        JSONObject gguf=info.optJSONObject("gguf");String arch=gguf==null?"":gguf.optString("architecture");
        if(arch.isEmpty())try{JSONObject expanded=request(hfRequest("https://huggingface.co/api/models/"+id+"?expand%5B%5D=gguf"),"GET",null);gguf=expanded.optJSONObject("gguf");if(gguf!=null)arch=gguf.optString("architecture");}catch(Exception ignored){}
        return arch.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
    }
    private boolean guideTag(JSONObject info,String... wanted){
        JSONArray tags=info.optJSONArray("tags");if(tags==null)return false;
        for(int i=0;i<tags.length();i++){String t=tags.optString(i).toLowerCase(Locale.ROOT).replace('_','-');for(String w:wanted)if(t.equals(w))return true;}return false;
    }
    private String guideRole(String id,String file,JSONObject info){
        String f=file.toLowerCase(Locale.ROOT);
        if(f.contains("mmproj"))return "projector";
        if(guideHasIndex(info)&&file.isEmpty())return "pipeline";
        if(f.contains("lora")||guideTag(info,"lora","peft"))return "lora";
        if(f.contains("vae")||(!guideHasIndex(info)&&guideTag(info,"vae","autoencoder")))return "vae";
        if(f.contains("text_encoder")||f.contains("text-encoder")||(!guideHasIndex(info)&&guideTag(info,"text-encoder","text-encoder-only")))return "encoder";
        boolean gguf=f.endsWith(".gguf")||ggufModel(id);JSONArray siblings=info.optJSONArray("siblings");
        if(!gguf&&file.isEmpty()&&siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject x=siblings.optJSONObject(i);if(x!=null&&x.optString("rfilename").endsWith(".gguf")){gguf=true;break;}}
        if(gguf&&!guideHasIndex(info)){
            String a=guideGgufArchitecture(id,info);
            if(a.matches("qwen[0-9]*(vl|moe|vlmoe|next)?|llama[0-9]*|mistral[0-9]*|gemma[0-9]*|t5(encoder)?|clip|bert|umt5|phi[0-9]*"))return "encoder";
        }
        if(!guideHasIndex(info)&&info.optString("pipeline_tag").matches("text-generation|image-text-to-text|feature-extraction|text-classification|sentence-similarity"))return "encoder";
        return "main";
    }

    private String approvedPlan="";
    private long approvedPlanAt;
    private String planKey(String main){return main+"\n"+modelSource(main)+"\n"+imageComponents.toString()+"\n"+imageLoras.toString();}
    private boolean planApproved(String main){return planKey(main).equals(approvedPlan)&&SystemClock.elapsedRealtime()-approvedPlanAt<300000;}
    private boolean unsupportedEncoderGguf(String value,String arch){
        return value.toLowerCase(Locale.ROOT).endsWith(".gguf")&&(arch.startsWith("qwen3vl")||arch.startsWith("qwen2vl")||arch.startsWith("qwen25vl")||!knownEncoderImageBase(value.split("::",2)[0]).isEmpty());
    }
    private boolean guideFileExists(JSONObject info,String name){
        JSONArray a=info.optJSONArray("siblings");if(a!=null)for(int i=0;i<a.length();i++){JSONObject f=a.optJSONObject(i);if(f!=null&&name.equals(f.optString("rfilename")))return true;}return false;
    }
    private JSONObject checkedModelInfo(String id)throws Exception{
        JSONObject info=guideInfo(id);if(appleOnlyRepo(info))throw new IOException("Apple向け形式はこの実行方式に非対応: "+id);
        if(hfGated(info))checkHfRepoAccess(id,hfAccess);return info;
    }
    private void unsupportedEncoderDialog(String selected,String base){
        AlertDialog.Builder b=new StudioDialogBuilder(this).setTitle("この部品は現在の実行方式に非対応").setMessage(shortModel(selected)+"\n\nQwen-VL GGUFを現在のTransformersで読み込むことはできません。GPUの新規確保前に停止しました。\n\n標準モデルならこの追加部品なしで試せます。ただし同じ出力にはなりません。");
        if(!base.isEmpty())b.setPositiveButton("標準モデルを使う",(d,w)->{if(workspaceLocked())return;applyGuidedModel(base,"");if(base.equals(model.getText().toString().trim())){for(String slot:COMPONENT_SLOTS)if(imageComponents.optString(slot).equals(selected))imageComponents.remove(slot);renderImageControls();rememberDraft();}});
        b.setNeutralButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+selected.split("::",2)[0])).setNegativeButton("閉じる",null).show();
    }
    private void preflightImagePlan(String main){
        String key=planKey(main),source=modelSource(main);JSONObject parts;JSONArray adapters;
        try{parts=new JSONObject(imageComponents.toString());adapters=new JSONArray(imageLoras.toString());}catch(Exception e){toast("構成を確認できません");return;}
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("生成前の構成チェック").setMessage("本体・追加部品・LoRA・利用許可を確認中。GPUを新たに確保する前に実行します。").setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{
            ArrayList<String> errors=new ArrayList<>(),warnings=new ArrayList<>(),badSlots=new ArrayList<>();ArrayList<Integer> badLoras=new ArrayList<>();
            String id=main.split("::",2)[0],file=main.contains("::")?main.split("::",2)[1]:"",base=parts.optString("base"),effective=base.isEmpty()?id:base;
            JSONObject mainInfo=null,index=null;LinkedHashSet<String> refs=new LinkedHashSet<>();refs.add(id);refs.add(effective);
            if("web".equals(source))try{
                mainInfo=checkedModelInfo(id);String role=guideRole(id,file,mainInfo);
                if(!"main".equals(role)&&!"pipeline".equals(role))errors.add("本体欄に画像生成以外の部品があります。構成の自動確認から選び直してください。");
                if(!file.isEmpty()&&!guideFileExists(mainInfo,file))errors.add("本体ファイルがありません: "+file);
                if("pipeline".equals(role)&&!base.isEmpty())errors.add("完全なモデルではベース構成の指定は不要です。");
                guideRefs(mainInfo,refs);
                if(base.isEmpty()&&!guideHasIndex(mainInfo))warnings.add("単体モデルの重み・構造は実行時に検証します。");
            }catch(Exception e){errors.add("本体: "+String.valueOf(e.getMessage()));}
            if("web".equals(source)||!base.isEmpty())try{
                JSONObject bi=effective.equals(id)&&mainInfo!=null?mainInfo:checkedModelInfo(effective);
                if(!base.isEmpty()&&!guideHasIndex(bi))errors.add("ベースに完全な画像生成構成がありません: "+base);
                if(guideFileExists(bi,"model_index.json"))index=request(hfRequest("https://huggingface.co/"+effective+"/raw/main/model_index.json"),"GET",null);
                if(adapters.length()>0&&guideFileExists(bi,"modular_model_index.json"))errors.add("このモジュラー形式ではLoRAにまだ対応していません。LoRAを外すか標準Diffusers版を選んでください。");
                guideRefs(bi,refs);
            }catch(Exception e){errors.add("ベース構成: "+String.valueOf(e.getMessage()));}
            for(String slot:COMPONENT_SLOTS){
                if("base".equals(slot))continue;String value=parts.optString(slot);if(value.isEmpty())continue;
                try{
                    String[] p=value.split("::",2);JSONObject info=checkedModelInfo(p[0]);String loc=p.length>1?p[1]:"";boolean gguf=loc.toLowerCase(Locale.ROOT).endsWith(".gguf");
                    if(gguf){if(!guideFileExists(info,loc))throw new IOException("指定ファイルがありません");String arch=guideGgufArchitecture(p[0],info);if(unsupportedEncoderGguf(value,arch))throw new IOException("Qwen-VL GGUFは現在のローダー非対応です");if(index!=null){JSONArray spec=index.optJSONArray(slot);if(spec==null||!"transformers".equals(spec.optString(0)))throw new IOException("GGUF対応の部品欄ではありません");}warnings.add(slot+" のGGUF重みは実行時に検証します。");}
                    else if(!guideFileExists(info,loc.isEmpty()?"config.json":loc+"/config.json"))throw new IOException("部品の設定ファイルがありません");
                    if(index!=null){JSONArray spec=index.optJSONArray(slot);if(spec==null||spec.isNull(0)||spec.isNull(1))throw new IOException("この本体に該当する部品欄がありません");}
                }catch(Exception e){badSlots.add(slot);errors.add(slot+": "+String.valueOf(e.getMessage()));}
            }
            for(int i=0;i<adapters.length();i++){
                JSONObject l=adapters.optJSONObject(i);if(l==null)continue;String rid=l.optString("repo");
                try{JSONObject info=checkedModelInfo(rid);if(!guideFileExists(info,l.optString("file")))throw new IOException("指定ファイルがありません");LinkedHashSet<String> ancestry=new LinkedHashSet<>();guideRefs(info,ancestry);boolean match=false;for(String ref:ancestry)if(refs.contains(ref)){match=true;break;}if(!match)warnings.add("LoRA "+shortModel(rid)+" の対応本体を配布情報から確認できません。");}
                catch(Exception e){badLoras.add(i);errors.add("LoRA "+shortModel(rid)+": "+String.valueOf(e.getMessage()));}
            }
            ui(()->{
                if(isDestroyed()||!loading.isShowing())return;loading.dismiss();if(workspaceLocked()||!key.equals(planKey(model.getText().toString().trim())))return;
                if(!errors.isEmpty()){AlertDialog.Builder b=new StudioDialogBuilder(this).setTitle("生成前に解決が必要です").setMessage(String.join("\n\n",errors)+"\n\nGPUを新たに確保していません。");
                    if(!badSlots.isEmpty()||!badLoras.isEmpty())b.setPositiveButton("問題の追加部品を外して再確認",(d,w)->{if(workspaceLocked()||!key.equals(planKey(model.getText().toString().trim())))return;for(String slot:badSlots)imageComponents.remove(slot);for(int i=badLoras.size()-1;i>=0;i--)imageLoras.remove(badLoras.get(i));renderImageControls();rememberDraft();preflightImagePlan(main);});
                    b.setNeutralButton("本体・構成を選び直す",(d,w)->startImageGuide(main)).setNegativeButton("閉じる",null).show();return;}
                Runnable go=()->{if(workspaceLocked()||!key.equals(planKey(model.getText().toString().trim())))return;approvedPlan=key;approvedPlanAt=SystemClock.elapsedRealtime();generate(true);};
                if(warnings.isEmpty()){go.run();return;}
                new StudioDialogBuilder(this).setTitle("一部は実行時に検証").setMessage(String.join("\n\n",new LinkedHashSet<>(warnings))+"\n\n生成成功を保証するものではありません。").setPositiveButton("この構成で試す",(d,w)->go.run()).setNegativeButton("取消",null).show();
            });
        });
    }
    private void guideLora(String id,String file,JSONObject info){
        ArrayList<String> files=new ArrayList<>();JSONArray siblings=info.optJSONArray("siblings");
        if(siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject f=siblings.optJSONObject(i);if(f==null)continue;String n=f.optString("rfilename");if(n.endsWith(".safetensors")&&!n.contains("-of-")&&!n.startsWith("/")&&!n.contains("..")&&(file.isEmpty()||file.equals(n)))files.add(n);}
        if(files.isEmpty()){toast("対応するLoRAファイルがありません");return;}
        if(files.size()==1){guideLoraBase(id,files.get(0),info);return;}
        new StudioDialogBuilder(this).setTitle("追加するLoRAを選ぶ").setItems(files.toArray(new String[0]),(d,i)->guideLoraBase(id,files.get(i),info)).setNegativeButton("取消",null).show();
    }
    private void guideLoraBase(String id,String file,JSONObject info){
        LinkedHashSet<String> ancestry=new LinkedHashSet<>();guideRefs(info,ancestry);String current=model.getText().toString().trim(),currentId=current.split("::",2)[0],currentBase=imageComponents.optString("base");
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("LoRAに対応する本体を探しています").setMessage(id).setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{
            ArrayList<String> bases=new ArrayList<>();
            if(imageMode&&(ancestry.contains(currentId)||(!currentBase.isEmpty()&&ancestry.contains(currentBase))))bases.add(current);
            for(String ref:ancestry){if(bases.size()>=6||ref.isEmpty()||!validComponentChoice("base",ref)||ref.equals(current))continue;try{JSONObject meta=checkedModelInfo(ref);if(guideFileExists(meta,"model_index.json")&&!guideFileExists(meta,"modular_model_index.json"))bases.add(ref);}catch(Exception ignored){}}
            ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();if(workspaceLocked())return;
                if(bases.isEmpty()){new StudioDialogBuilder(this).setTitle("対応する本体を特定できません").setMessage("LoRAの配布情報に利用できる画像生成本体が見つかりませんでした。互換性を推測して自動追加することはしません。").setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();return;}
                new StudioDialogBuilder(this).setTitle("LoRAと本体を組み合わせる").setItems(bases.toArray(new String[0]),(d,i)->{String target=bases.get(i);if(workspaceLocked())return;addModel(target,true);openMode(true);selectModel(target);if(!target.equals(model.getText().toString().trim()))return;
                    if(imageLoras.length()>=3){toast("追加モデルは3件までです");return;}for(int j=0;j<imageLoras.length();j++){JSONObject l=imageLoras.optJSONObject(j);if(l!=null&&id.equals(l.optString("repo"))&&file.equals(l.optString("file"))){toast("追加済みです");return;}}
                    try{imageLoras.put(obj("repo",id,"file",file,"weight",0.7));renderImageControls();rememberDraft();toast("LoRAを自動配置しました");}catch(Exception e){toast("追加失敗");}
                }).setNegativeButton("取消",null).show();
            });
        });
    }

    private void guideNonMain(String role,String id,String file,JSONObject info){
        if("encoder".equals(role)){guideEncoderFiles(id,file,info);return;}if("lora".equals(role)){guideLora(id,file,info);return;}
        String explanation="projector".equals(role)?"これは視覚投影の補助ファイルです。単独では使えません。": "lora".equals(role)?"これは追加学習の部品です。画像生成本体を選んでからLoRA設定で追加してください。":"これはVAE（画像変換部品）です。本体を選んでからモデル構成で指定してください。VAE GGUF・単独Safetensorsは現在非対応です。";
        new StudioDialogBuilder(this).setTitle("画像生成本体ではありません").setMessage(explanation+"\n\nGPUは使用していません。").setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();
    }
    private void guideEncoderFiles(String id,String file,JSONObject info){
        ArrayList<String> candidates=new ArrayList<>();JSONArray a=info.optJSONArray("siblings");if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.optJSONObject(i);if(x==null)continue;String f=x.optString("rfilename"),n=f.toLowerCase(Locale.ROOT);if(n.endsWith(".gguf")&&!n.contains("mmproj")&&!n.contains("-of-")&&!n.contains("vae")&&!n.contains("lora")&&validModel(id+"::"+f))candidates.add(f);}
        if(!file.isEmpty()){if(!candidates.contains(file)){new StudioDialogBuilder(this).setTitle("この部品形式は自動配置できません").setMessage("対応するText Encoder GGUFまたは完全なTransformersリポジトリを選んでください。").setPositiveButton("閉じる",null).show();return;}resolveGuideEncoder(id+"::"+file,info);return;}
        if(candidates.isEmpty()){resolveGuideEncoder(id,info);return;}
        candidates.sort(Comparator.comparingInt(this::ggufRank).thenComparing(Comparator.naturalOrder()));
        if(candidates.size()==1){resolveGuideEncoder(id+"::"+candidates.get(0),info);return;}
        String[] labels=new String[candidates.size()];for(int i=0;i<labels.length;i++){String f=candidates.get(i);labels[i]=f+(i==0?" · 軽量候補":"");}
        new StudioDialogBuilder(this).setTitle("プロンプトを理解する部品を選択").setItems(labels,(d,i)->resolveGuideEncoder(id+"::"+candidates.get(i),info)).setNegativeButton("取消",null).show();
    }
    private String knownEncoderImageBase(String id){
        // The publisher explicitly identifies this Qwen3-VL encoder as a companion to Qwen-Image 2.1 Turbo.
        return "AtomicChat/Qwen-Image-2.1-Turbo-Uncensored-GGUF".equalsIgnoreCase(id)?"Qwen/Qwen-Image-2.1-Turbo":"";
    }
    private void resolveGuideEncoder(String selected,JSONObject info){
        if(workspaceLocked())return;
        String id=selected.split("::",2)[0],known=knownEncoderImageBase(id),current=model.getText().toString().trim();
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("画像生成本体と組み合わせを確認中").setMessage("選んだファイルはText Encoderです。対応する本体と空いている部品欄を探しています。GPUは使用しません。").setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{
            LinkedHashSet<String> refs=new LinkedHashSet<>();if(!known.isEmpty())refs.add(known);guideRefs(info,refs);
            ArrayList<String[]> options=new ArrayList<>();String arch=selected.toLowerCase(Locale.ROOT).endsWith(".gguf")?guideGgufArchitecture(id,info):"";
            for(String base:refs){if(!validComponentChoice("base",base)||base.isEmpty()||base.equals(id)||options.size()>=6)continue;
                try{JSONObject meta=guideInfo(base);if(!guideHasIndex(meta)||appleOnlyRepo(meta))continue;if(hfGated(meta))checkHfRepoAccess(base,hfAccess);
                    JSONObject index=request(hfRequest("https://huggingface.co/"+base+"/raw/main/model_index.json"),"GET",null);
                    for(String slot:new String[]{"text_encoder","text_encoder_2","text_encoder_3"}){JSONArray spec=index.optJSONArray(slot);if(spec==null||!"transformers".equals(spec.optString(0)))continue;String cls=spec.optString(1).toLowerCase(Locale.ROOT);
                        if(!arch.isEmpty()&&!cls.replaceAll("[^a-z0-9]","").startsWith(arch))continue;
                        if(arch.isEmpty()&&!base.equals(known))continue;
                        options.add(new String[]{base,slot,spec.optString(1)});
                    }
                }catch(Exception ignored){}
            }
            ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();if(workspaceLocked())return;
                if(unsupportedEncoderGguf(selected,arch)){unsupportedEncoderDialog(selected,options.isEmpty()?known:options.get(0)[0]);return;}if(options.isEmpty()){new StudioDialogBuilder(this).setTitle("対応する画像生成本体を特定できません").setMessage("このモデルはText Encoderです。配布情報から互換性のある組み合わせを確認できなかったため、自動では配置しません。GPUは使用していません。\n\n現在の本体: "+shortModel(current)).setPositiveButton("モデルを探す",(d,w)->{libraryImages=true;libraryVideo=false;showPage("library");}).setNeutralButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();return;}
                String[] labels=new String[options.size()];for(int i=0;i<labels.length;i++)labels[i]=options.get(i)[0]+"\n"+options.get(i)[1];
                if(options.size()==1){confirmGuideEncoder(selected,options.get(0));return;}
                new StudioDialogBuilder(this).setTitle("対応する組み合わせを選択").setItems(labels,(d,i)->confirmGuideEncoder(selected,options.get(i))).setNegativeButton("取消",null).show();
            });
        });
    }
    private void confirmGuideEncoder(String selected,String[] choice){
        String base=choice[0],slot=choice[1];boolean gguf=selected.toLowerCase(Locale.ROOT).endsWith(".gguf");
        String warning=gguf?"\n\nGGUFは配布元の実行エンジンと異なる場合があります。特に視覚モデルの分離ファイルはTransformersで読み込めない可能性があります。実際の重みの互換性は読み込み時に検証します。":"\n\n重みの互換性は読み込み時に検証します。";
        new StudioDialogBuilder(this).setTitle("必要な部品を自動配置").setMessage("画像を描く本体\n"+base+"\n\nプロンプトを理解する部品\n"+shortModel(selected)+" → "+slot+"\n\nVAE・その他\n本体の標準部品を使用"+warning).setPositiveButton("この構成を使う",(d,w)->{
            if(workspaceLocked())return;addModel(base,true);openMode(true);selectModel(base);if(!base.equals(model.getText().toString().trim()))return;
            imageComponents=new JSONObject();try{imageComponents.put(slot,selected);}catch(Exception ignored){}
            refreshComponentSummary();rememberDraft();toast("本体とText Encoderを自動配置しました");
        }).setNeutralButton("標準の本体だけ使う",(d,w)->{if(workspaceLocked())return;applyGuidedModel(base,"");imageComponents=new JSONObject();refreshComponentSummary();rememberDraft();}).setNegativeButton("取消",null).show();
    }
    // Recheck old saved selections before any new GPU allocation. A failed network check is not approval.
    private void preflightGgufMain(String selected){
        String[] parts=selected.split("::",2);String id=parts[0],file=parts[1];
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("生成前のモデル確認").setMessage("本体と部品の役割を確認しています。GPUはまだ使用しません。").setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{try{JSONObject info=guideInfo(id);String role=guideRole(id,file,info);ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();if(workspaceLocked()||!selected.equals(model.getText().toString().trim()))return;
            if(!"main".equals(role)){guideNonMain(role,id,file,info);return;}
            roleCheckedGgufs.add(selected);generate(true);
        });}catch(Exception ex){ui(()->{if(!loading.isShowing())return;loading.dismiss();new StudioDialogBuilder(this).setTitle("モデル情報を確認できません").setMessage("GPUを使う前に停止しました。\n"+String.valueOf(ex.getMessage())).setPositiveButton("閉じる",null).show();});}});
    }

    private String guidedKreaBase(String id,String file){if(!"comfy-org/krea-2".equalsIgnoreCase(id))return "";String n=file.toLowerCase(Locale.ROOT);return n.contains("turbo")?"krea/Krea-2-Turbo":n.contains("raw")?"krea/Krea-2-Raw":"";}
    private void guideRefs(JSONObject info,LinkedHashSet<String> out){
        JSONObject card=info.optJSONObject("cardData");Object base=card==null?null:card.opt("base_model");
        if(base instanceof String)out.add((String)base);else if(base instanceof JSONArray){JSONArray a=(JSONArray)base;for(int i=0;i<a.length();i++)out.add(a.optString(i));}
        JSONArray tags=info.optJSONArray("tags");if(tags!=null)for(int i=0;i<tags.length();i++){String t=tags.optString(i);if(t.startsWith("base_model:"))out.add(t.substring(t.lastIndexOf(':')+1));}
    }
    private void startImageGuide(String selected){
        if(workspaceLocked()){toast("生成完了後に構成を確認できます");return;}
        if(promptHelperRepo(selected)){guidePromptHelper();return;}
        if(!validModel(selected)){toast("モデルIDを確認してください");return;}
        final String id=selected.split("::",2)[0],file=selected.contains("::")?selected.split("::",2)[1]:"";
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("モデル構成を確認中").setMessage("GPUを使わず、配布形式と必要な部品を確認しています。\n"+id).setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{try{
            JSONObject info=guideInfo(id);boolean pipeline=guideHasIndex(info);boolean apple=appleOnlyRepo(info);JSONArray siblings=info.optJSONArray("siblings");ArrayList<String> files=new ArrayList<>();
            if(siblings!=null)for(int i=0;i<siblings.length();i++){JSONObject f=siblings.optJSONObject(i);if(f==null)continue;String n=f.optString("rfilename");if(guideDenoiserFile(n)&&validModel(id+"::"+n))files.add(n);}
            boolean gated=hfGated(info);String access="";if(gated)try{checkHfRepoAccess(id,hfAccess);}catch(Exception ex){access=String.valueOf(ex.getMessage());}
            final String accessError=access;final boolean full=pipeline;final String task=info.optString("pipeline_tag");final String role=guideRole(id,file,info);
            ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();
                if(!accessError.isEmpty()){new StudioDialogBuilder(this).setTitle("利用許可が必要です").setMessage(accessError+"\n\n"+id).setPositiveButton("利用条件を開く",(d,w)->openHfPage("https://huggingface.co/"+id)).setNeutralButton("認証を設定",(d,w)->showHfAccount()).setNegativeButton("閉じる",null).show();return;}
                if(apple){new StudioDialogBuilder(this).setTitle("Apple向けのモデルです").setMessage("MLX/MFLUX形式はColabのNVIDIA CUDAでは実行できません。Diffusers版または互換GGUFを探してください。").setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();return;}
                if(!"main".equals(role)&&!"pipeline".equals(role)){guideNonMain(role,id,file,info);return;}
                if(!file.isEmpty()){if(!files.contains(file)){toast("画像生成本体のファイルとして確認できません");return;}guideBaseForFile(id,file,info);return;}
                if(full){new StudioDialogBuilder(this).setTitle("自動構成で使えます").setMessage("画像生成パイプラインが見つかりました。Text Encoder・VAEなどの必要部品は構成に従って自動取得します。\n\n"+id+"\n※GPU上での動作保証ではありません。").setPositiveButton("このモデルを使う",(d,w)->applyGuidedModel(id,"")).setNegativeButton("取消",null).show();return;}
                if(files.isEmpty()){new StudioDialogBuilder(this).setTitle("画像生成本体を確認できません").setMessage("Diffusers構成も対応候補の本体ファイルもありません。補助モデル・LoRA・別エンジン用の可能性があります。\n"+task).setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();return;}
                if(task.matches("text-generation|image-text-to-text|feature-extraction|text-classification|sentence-similarity")){new StudioDialogBuilder(this).setTitle("画像生成本体ではない可能性").setMessage("配布元の用途は "+task+" です。Text Encoderなどの部品ならモデル構成画面から指定してください。").setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+id)).setNegativeButton("閉じる",null).show();return;}
                files.sort(Comparator.comparingInt((String n)->n.endsWith(".gguf")?ggufRank(n):n.contains("bf16")?1:n.contains("fp8")?2:5).thenComparing(Comparator.naturalOrder()));
                String[] labels=new String[files.size()];for(int i=0;i<labels.length;i++){String n=files.get(i);String b=guidedKreaBase(id,n);labels[i]=n+(b.isEmpty()?"":"\n"+shortModel(b));}
                new StudioDialogBuilder(this).setTitle("画像生成本体を選択").setItems(labels,(d,i)->guideBaseForFile(id,files.get(i),info)).setNegativeButton("取消",null).show();
            });
        }catch(Exception ex){ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();new StudioDialogBuilder(this).setTitle("モデル情報を確認できません").setMessage(String.valueOf(ex.getMessage())+"\n通信・認証を確認してください。GPUは使用していません。").setPositiveButton("閉じる",null).show();});}});
    }
    private void guideBaseForFile(String id,String file,JSONObject info){
        if(workspaceLocked())return;
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("必要なベース構成を探しています").setMessage(file).setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{LinkedHashSet<String> pending=new LinkedHashSet<>(),seen=new LinkedHashSet<>();ArrayList<String> available=new ArrayList<>(),restricted=new ArrayList<>();String krea=guidedKreaBase(id,file);if(!krea.isEmpty())pending.add(krea);else{if(guideHasIndex(info))pending.add(id);guideRefs(info,pending);if(pending.isEmpty()){String key=(id+" "+file).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");if(key.contains("flux3imageklein"))pending.add("black-forest-labs/flux-3-image-klein"+(key.contains("base")?"-base":""));else if(key.contains("flux2klein4b")||key.contains("flux2kleinbase4b"))pending.add("black-forest-labs/FLUX.2-klein-"+(key.contains("base")?"base-":"")+"4B");else if(key.contains("flux2klein9b")||key.contains("flux2kleinbase9b"))pending.add("black-forest-labs/FLUX.2-klein-"+(key.contains("base")?"base-":"")+"9B");}}
            for(int depth=0;depth<3&&!pending.isEmpty()&&available.isEmpty();depth++){LinkedHashSet<String> next=new LinkedHashSet<>();for(String candidate:pending){if(seen.size()>=12||candidate.isEmpty()||!validComponentChoice("base",candidate)||!seen.add(candidate)||promptHelperRepo(candidate))continue;try{JSONObject metadata=candidate.equals(id)?info:guideInfo(candidate);if(guideHasIndex(metadata)&&!appleOnlyRepo(metadata)){available.add(candidate);if(hfGated(metadata))try{checkHfRepoAccess(candidate,hfAccess);}catch(Exception ex){restricted.add(candidate);}}else guideRefs(metadata,next);}catch(Exception ignored){}}pending=next;}
            ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();showGuideBaseChoice(id,file,available,restricted);});
        });
    }
    private void showGuideBaseChoice(String id,String file,ArrayList<String> bases,ArrayList<String> restricted){
        LinearLayout body=column();body.setPadding(dp(16),dp(8),dp(16),dp(8));caption(body,"本体："+file);
        caption(body,"ベース構成は画像を描く手順と、Text Encoder・VAEなどの取得元です。本体の重みは選んだファイルを使います。");
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog d=new StudioDialogBuilder(this).setTitle(bases.isEmpty()?"ベース構成の指定が必要":"本体と必要部品を組み合わせる").setView(scroll).setNegativeButton("取消",null).create();
        for(String base:bases){boolean locked=restricted.contains(base);Button b=button(body,(locked?"利用許可が必要 · ":"候補 · ")+base,v->{d.dismiss();if(locked){new StudioDialogBuilder(this).setTitle("ベース構成へのアクセスが必要").setMessage(base+"\n利用条件への同意後、Hugging Face認証を設定してもう一度確認してください。").setPositiveButton("利用条件を開く",(x,w)->openHfPage("https://huggingface.co/"+base)).setNeutralButton("認証を設定",(x,w)->showHfAccount()).setNegativeButton("閉じる",null).show();}else applyGuidedModel(id+"::"+file,base);});setStudioButtonIcon(b,locked?"external":"check");}
        if(bases.isEmpty())caption(body,"自動で特定できませんでした。モデルカードにあるDiffusers版を指定してください。SD1.x・SDXL等の一体型チェックポイントなら従来の自動判定も試せます。");
        EditText manual=field(body,"ベース構成のID（任意）","");
        button(body,"指定した構成を確認",v->{String base=manual.getText().toString().trim();if(base.isEmpty()||!validComponentChoice("base",base)||promptHelperRepo(base)){manual.setError("画像生成用の完全なリポジトリIDを指定してください");return;}d.dismiss();verifyManualGuideBase(id+"::"+file,base);});
        if(bases.isEmpty())button(body,"従来の自動判定を試す（互換性未確認）",v->{d.dismiss();applyGuidedModel(id+"::"+file,"");});
        button(body,"配布ページ・説明を開く",v->openHfPage("https://huggingface.co/"+id));d.show();
    }
    private void verifyManualGuideBase(String selected,String base){
        AlertDialog loading=new StudioDialogBuilder(this).setTitle("ベース構成を確認中").setMessage(base).setNegativeButton("取消",null).create();loading.show();
        catalog.execute(()->{String error="";try{JSONObject i=guideInfo(base);if(!guideHasIndex(i)||appleOnlyRepo(i))throw new IOException("Diffusersのパイプライン設定がありません。画像生成の公式版などを指定してください。");if(hfGated(i))checkHfRepoAccess(base,hfAccess);}catch(Exception e){error=String.valueOf(e.getMessage());}final String problem=error;ui(()->{if(isDestroyed()||!loading.isShowing())return;loading.dismiss();if(problem.isEmpty())applyGuidedModel(selected,base);else new StudioDialogBuilder(this).setTitle("ベース構成を利用できません").setMessage(problem).setPositiveButton("配布ページ",(d,w)->openHfPage("https://huggingface.co/"+base)).setNegativeButton("閉じる",null).show();});});
    }
    private void applyGuidedModel(String selected,String base){
        if(workspaceLocked())return;
        addModel(selected,true);openMode(true);selectModel(selected);
        if(!selected.equals(model.getText().toString().trim()))return;
        try{if(base.isEmpty())imageComponents.remove("base");else imageComponents.put("base",base);}catch(Exception ignored){}
        refreshComponentSummary();rememberDraft();toast(base.isEmpty()?"モデルを選択しました":"本体とベース構成を設定しました");
    }
    private void inspectImageModel(String id){startImageGuide(id);}

    private final Map<String,JSONArray> librarySearchResults=new HashMap<>();
    private final Map<String,String> librarySearchQueries=new HashMap<>(),librarySearchErrors=new HashMap<>();
    private final Map<String,Long> librarySearchRequests=new HashMap<>();
    private final Set<String> librarySearchLoading=new HashSet<>();
    private long librarySearchSerial=0;
    private boolean libraryRendered=false;
    private String libraryRenderedMode="";
    private String libraryModeKey(){return libraryVideo?"video":libraryImages?"image":"text";}
    private void renderSearchResults(JSONArray arr,boolean pic,String q){
        libraryRows.removeAllViews();int shown=0;
        for(int n=0;n<arr.length();n++){JSONObject m=arr.optJSONObject(n);if(m==null)continue;String id=m.optString("id",m.optString("modelId"));if(!validModel(id)||savedOnly&&!driveSaved(id)&&!hasSavedCheckpoint(id))continue;String tag=m.optString("library_name","形式未確認");modelRow(id,tag+" · "+m.optLong("downloads",0)+" downloads",pic);shown++;}
        libraryHint.setText("検索結果 "+shown+" 件 · "+q);if(shown==0)caption(libraryRows,"該当するモデルがありません");spaceRowChildren(libraryRows);
    }

    private void renderLibrary(){
        if(libraryRows==null)return;
        libraryType.setText((libraryVideo?"動画":libraryImages?"画像":"文章")+"　▾");storageFilter.setText(savedOnly?"保存済み":"すべて");
        driveConnect.setText(driveReady()?"接続済み":"接続");
        String mode=libraryModeKey();libraryRendered=true;libraryRenderedMode=mode;JSONArray cached=librarySearchResults.get(mode);
        if(cached!=null){renderSearchResults(cached,libraryImages,librarySearchQueries.get(mode));if(librarySearchLoading.contains(mode))libraryHint.setText("検索中…");return;}
        libraryRows.removeAllViews();libraryHint.setText(librarySearchLoading.contains(mode)?"検索中…":librarySearchErrors.containsKey(mode)?librarySearchErrors.get(mode):savedOnly?"保存済みモデル":"おすすめ・追加済みモデル");
        Collection<String> ids=libraryVideo?videoModels():models(libraryImages);
        int count=0;for(String id:ids){if(savedOnly&&!driveSaved(id)&&!hasSavedCheckpoint(id))continue;modelRow(id,libraryVideo?"動画 · Diffusers":libraryImages?"画像 · Diffusers":"文章 · Transformers",libraryImages);count++;}
        if(count==0)caption(libraryRows,"保存済みモデルはありません");spaceRowChildren(libraryRows);
    }
    private void searchModels(){String q=search.getText().toString().trim();boolean vid=libraryVideo,pic=libraryImages;String mode=libraryModeKey();long requestId=++librarySearchSerial;librarySearchRequests.put(mode,requestId);librarySearchLoading.add(mode);librarySearchErrors.remove(mode);libraryHint.setText("検索中…");catalog.execute(()->{try{
        HttpUrl url=HttpUrl.get("https://huggingface.co/api/models").newBuilder().addQueryParameter("search",q).addQueryParameter("pipeline_tag",vid?"text-to-video":pic?"text-to-image":"text-generation").addQueryParameter("sort","downloads").addQueryParameter("direction","-1").addQueryParameter("limit","30").build();
        JSONArray arr=new JSONArray();HashSet<String> found=new HashSet<>();for(String task:vid?new String[]{"text-to-video","image-to-video"}:pic?(q.isEmpty()?new String[]{"text-to-image","image-to-image"}:new String[]{"text-to-image","image-to-image","gguf"}):new String[]{"text-generation"}){HttpUrl.Builder endpointBuilder=url.newBuilder();if(task.equals("gguf")){endpointBuilder.removeAllQueryParameters("pipeline_tag").addQueryParameter("filter","gguf");}else endpointBuilder.setQueryParameter("pipeline_tag",task);HttpUrl endpoint=endpointBuilder.build();try(Response res=http.newCall(new Request.Builder().url(endpoint).build()).execute()){if(!res.isSuccessful()||res.body()==null){if(arr.length()==0&&task.equals(vid?"text-to-video":pic?"text-to-image":"text-generation"))throw new IOException("HTTP "+res.code());continue;}JSONArray rows=new JSONArray(res.body().string());for(int i=0;i<rows.length();i++){JSONObject m=rows.optJSONObject(i);if(m!=null&&(!task.equals("gguf")||m.optString("pipeline_tag").matches("text-to-image|image-to-image")||m.optString("id",m.optString("modelId")).toLowerCase(Locale.ROOT).matches(".*(flux|z-image|qwen-image|stable-diffusion|sdxl).*"))&&found.add(m.optString("id",m.optString("modelId"))))arr.put(m);}}}
        ui(()->{if(!Objects.equals(librarySearchRequests.get(mode),requestId))return;librarySearchLoading.remove(mode);librarySearchResults.put(mode,arr);librarySearchQueries.put(mode,q);if(mode.equals(libraryModeKey()))renderLibrary();});
        }catch(Exception e){ui(()->{if(!Objects.equals(librarySearchRequests.get(mode),requestId))return;librarySearchLoading.remove(mode);librarySearchErrors.put(mode,"検索失敗: "+e.getClass().getSimpleName());if(mode.equals(libraryModeKey()))libraryHint.setText(librarySearchErrors.get(mode));});}});}
    private void retrySavedResult(){if(runtime.isEmpty()||busy||authPending)return;if(executing){resultAuthNeeded=true;authorize();return;}if(getPreferences(0).getString(PENDING,"").isEmpty()){toast("未回収の生成結果はありません");return;}uncertain=false;if(token.isEmpty()||"HTTP 401".equals(balanceError)||"HTTP 403".equals(balanceError))authorize();else resumePending();}
    private void restartStudioKernel(){
        if(workspaceLocked()||uncertain||runtime.isEmpty()||token.isEmpty()||kernel.isEmpty()||!runtime.equals(kernelRuntime)||!getPreferences(0).getString(PENDING,"").isEmpty())return;
        new StudioDialogBuilder(this).setTitle("Python環境を再起動").setMessage("GPUは解放しません。読み込み済みモデルとPythonの変数は消去されますが、生成済みファイルは残ります。次の生成で新しいカーネルを起動します。").setNegativeButton("取消",null).setPositiveButton("再起動",(d,w)->{
            if(workspaceLocked()||uncertain||!getPreferences(0).getString(PENDING,"").isEmpty())return;
            final String target=runtime,old=kernel;if(old.isEmpty()||!target.equals(kernelRuntime))return;
            job(()->{state("Python環境を再起動中…");JSONObject c=connectionFor(target);try{request(proxy(c,"/api/kernels/"+old),"DELETE",null);}catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;}kernel="";kernelRuntime="";note("Python kernel reset; GPU retained: "+target);state("Python環境を再起動しました · GPU維持");},()->{armIdle();toast("次の生成でモデルを読み込み直します");});
        }).show();
    }
    private void buildRuntime(){
        LinearLayout p=page("runtime");pageHeading(p,"GPU管理","接続・ランタイム・通知","sliders");LinearLayout rc=card(p,0xffffffff);sectionHeading(rc,"ランタイム","gpu");runtimeInfo=label(rc,"GPU 未接続",15);
        connect=button(rc,"Googleでログイン",v->authorize());primary(connect);gpu=new Spinner(this);rc.addView(gpu,new LinearLayout.LayoutParams(-1,dp(52)));gpu.setVisibility(View.GONE);
        connectionMode=button(rc,"接続方式",v->chooseConnectionMode());create=button(rc,"ランタイムを起動",v->createRuntime());primary(create);release=button(rc,"ランタイムを解放",v->confirmRelease());setStudioButtonIcon(connect,"external");setStudioButtonIcon(create,"gpu");setStudioButtonIcon(release,"reset");recoverButton=button(rc,"生成済み結果を再取得・再認証",v->retrySavedResult());setStudioButtonIcon(recoverButton,"download");recoverButton.setVisibility(View.GONE);abandonRecoveryButton=button(rc,"結果確認を中止（GPU維持）",v->offerStopRecovery());abandonRecoveryButton.setVisibility(View.GONE);gpuRetryStop=button(rc,"GPU再試行を停止",v->cancelGpuRetry());setStudioButtonIcon(gpuRetryStop,"reset");gpuRetryStop.setVisibility(View.GONE);kernelResetButton=button(rc,"Python環境を再起動（GPU維持）",v->restartStudioKernel());setStudioButtonIcon(kernelResetButton,"reset");kernelResetButton.setVisibility(View.GONE);
        LinearLayout policies=card(p,0xfff4f7ff);sectionHeading(policies,"GPUの使い方","sliders");gpuPolicyButton=button(policies,"自動選択",v->chooseGpuPolicy());releasePolicyButton=button(policies,"自動解放",v->chooseReleasePolicy());caption(policies,"自動解放はこのアプリで確保したGPUのみ。生成・転送中は解放しません。");studioLine(policies);sectionHeading(policies,"モデル保持","layers");caption(policies,"文章・画像・動画の読み込み済みモデルを各1件保持。切り替え時は使っていないモデルをCPU RAMに退避して再利用します。GPU解放で消去されます。");
        LinearLayout advanced=column();advanced.setVisibility(View.GONE);button(p,"接続の詳細設定・診断",v->advanced.setVisibility(advanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));p.addView(advanced);
        Button notifications=button(p,"通知の設定・テスト",v->showNotificationDiagnostics());setStudioButtonIcon(notifications,"sliders");refresh=button(advanced,"GPU候補を更新",v->loadSpecs());test=button(advanced,"GPU接続テスト",v->execute("import torch\nprint(torch.__version__)\nprint(torch.cuda.get_device_name(0) if torch.cuda.is_available() else 'CPU only')"));
        project=field(advanced,"Google Cloud プロジェクト ID",getPreferences(0).getString("project",DEFAULT_PROJECT));manual=field(advanced,"テスト用 OAuth アクセストークン","");manual.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(advanced,"一時トークンで認可をテスト",v->{if(busy||executing||authPending)return;token=manual.getText().toString().trim();manual.setText("");resetBalance();loadBalance(false);loadSpecs();});TextView cert=caption(advanced,"パッケージ: "+getPackageName()+"\nSHA-1: "+certificateSha1());cert.setTextIsSelectable(true);
        button(p,"実行ログ",v->showLogs());caption(p,"UI revision 82");
    }
    private void refreshRuntimeInfo(){if(homePlan==null||runtimeInfo==null)return;if(gpuPolicyButton!=null){textIfChanged(gpuPolicyButton,"自動選択："+gpuPolicyNames[gpuPolicy]+"　⌄");textIfChanged(releasePolicyButton,"解放："+releasePolicyName()+"　⌄");enabled(gpuPolicyButton,!busy&&!executing&&!gpuDialog);enabled(releasePolicyButton,!busy&&!executing&&!gpuDialog);}if(connectionMode!=null){textIfChanged(connectionMode,"接続方式："+(useSessionApi?"Colabセッション":"公開API")+"　⌄");visibilityIfChanged(connectionMode,runtime.isEmpty()?View.VISIBLE:View.GONE);enabled(connectionMode,!busy&&!executing&&!authPending&&runtime.isEmpty());}textIfChanged(homePlan,token.isEmpty()?"未認証":plan);String elapsed=runtimeStart>0?String.format(Locale.US," · %02d:%02d",Math.max(0,System.currentTimeMillis()-runtimeStart)/60000,(Math.max(0,System.currentTimeMillis()-runtimeStart)/1000)%60):"";String s=runtime.isEmpty()?"未接続":(activeGpu.isEmpty()?"接続状態を確認":activeGpu.replace(" / SHAPE_STANDARD","").replace(" / SHAPE_HIGHMEM"," High RAM"))+elapsed;if(busy&&!runtime.isEmpty()&&runtimeStart==0)s="起動確認中";else if(uncertain&&!runtime.isEmpty())s="状態未確認";if(gpuRetryActive)s=gpuRetryTarget+(gpuRetryCancelled?" · 停止中":" · 確保待ち");textIfChanged(homeGpu,s);if(compactGpu!=null){String label=runtime.isEmpty()?"GPU":uncertain?"確認":activeGpu.isEmpty()?"接続中":activeGpu.split(" /")[0];if(!label.contentEquals(compactGpu.getText()))textIfChanged(compactGpu,label);}String idleInfo="";if(!runtime.isEmpty()&&!executing&&!busy&&!uncertain&&idleSince>0&&releasePolicy>=0){long left=Math.max(0,idleDelay()- (SystemClock.elapsedRealtime()-idleSince));idleInfo=String.format(Locale.US,"\n自動解放まで %d:%02d",left/60000,left/1000%60);}textIfChanged(runtimeInfo,s+idleInfo);textIfChanged(homeConnect,token.isEmpty()?"Googleでログイン":runtime.isEmpty()?"GPUを選ぶ":"GPU管理");textIfChanged(quickGpu,gpuRetryActive?"GPU待機":runtime.isEmpty()?"GPU":busy?"処理中":token.isEmpty()?"GPU確認":"GPU解放");}
    private void chooseGpuPolicy(){new StudioDialogBuilder(this).setTitle("GPU自動選択").setSingleChoiceItems(gpuPolicyNames,gpuPolicy,(d,i)->{gpuPolicy=i;getPreferences(0).edit().putInt("gpuPolicy",i).apply();refreshRuntimeInfo();d.dismiss();}).setNegativeButton("取消",null).show();}
    private void chooseReleasePolicy(){int[] values={0,5,10,30,-1};String[] names={"生成後すぐ解放","5分未使用で解放","10分未使用で解放","30分未使用で解放","手動で維持"};int index=1;for(int i=0;i<values.length;i++)if(values[i]==releasePolicy)index=i;new StudioDialogBuilder(this).setTitle("GPU解放のタイミング").setSingleChoiceItems(names,index,(d,i)->{releasePolicy=values[i];getPreferences(0).edit().putInt("releasePolicy",releasePolicy).apply();if(!runtime.isEmpty()&&!executing&&!busy&&!uncertain){idleSince=SystemClock.elapsedRealtime();autoReleaseBlocked=false;maintainIdleService();}refreshRuntimeInfo();d.dismiss();}).setNegativeButton("取消",null).show();}
    private long idleDelay(){return TimeUnit.MINUTES.toMillis(releasePolicy<=0?5:releasePolicy);}
    private void maintainIdleService(){if(releasePolicy>=0&&!runtime.isEmpty()&&!uncertain){beginTransfer();}else stopTransfer();}
    private void armIdle(){idleSince=SystemClock.elapsedRealtime();autoReleaseBlocked=false;maintainIdleService();}
    private void checkIdleRelease(){if(releasePolicy<0||idleSince==0||autoReleaseBlocked||runtime.isEmpty()||token.isEmpty()||busy||executing||authPending||gpuDialog||uncertain||!getPreferences(0).getString(PENDING,"").isEmpty())return;if(SystemClock.elapsedRealtime()-idleSince>=idleDelay()){autoReleaseBlocked=true;note("未使用タイムアウト: GPUを自動解放");releaseRuntime();}}
    private void confirmRelease(){if(runtime.isEmpty()||busy||token.isEmpty())return;new StudioDialogBuilder(this).setTitle("GPUを解放").setMessage(executing?(recoveryNotice?"通信切断後も生成が続いている可能性があります。解放すると結果を失います。":"実行中の生成も停止します。"):"次回の生成時に再接続します。").setNegativeButton("取消",null).setPositiveButton("解放",(d,w)->releaseRuntime()).show();}
    private void saveCurrentImage(){
        JSONObject selected=readWork(selectedWork);if(isBlind(selected)){shareBlindBatch(selected);return;}if(blindCanvas||!blindJobId().isEmpty())return;File full=selected==null?null:workMedia(selected);
        if(full!=null&&full.isFile()){exportMedia(full,"image",null);return;}
        if(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable){Bitmap bmp=((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap();exportMedia(null,"image",bmp);}
        else toast("画像が見つかりません");
    }
    private void exportWork(JSONObject entry){
        if(isBlind(entry)){shareBlindBatch(entry);return;}
        String kind=entry.optString("type");
        if("text".equals(kind)){exportText(entry.optString("result"));return;}
        File src=workMedia(entry);if(src==null||!src.isFile()){toast("作品ファイルが見つかりません");return;}
        exportMedia(src,kind,null);
    }
    private void exportText(String value){queueExport(null,"text",null,value);}
    private void exportMedia(File src,String kind,Bitmap fallback){queueExport(src,kind,fallback,null);}
    private void queueExport(File src,String kind,Bitmap fallback,String value){
        final boolean text="text".equals(kind),video="video".equals(kind);
        final String extension=text?".txt":video?".mp4":".png",mime=text?"text/plain":video?"video/mp4":"image/png",folder=text?"Download/Colab Studio":video?"Movies/Colab Studio":"Pictures/Colab Studio";
        if(Build.VERSION.SDK_INT<29){toast("Android 10以上が必要です");return;}
        final InputStream source;
        try{source=src==null?null:new FileInputStream(src);}catch(IOException ex){toast("作品ファイルを開けません");return;}
        toast("端末に保存中…");
        try{exportWorker.execute(()->{android.net.Uri uri=null;
            try(InputStream in=source){
                ContentValues cv=new ContentValues();cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"Colab-"+System.currentTimeMillis()+"-"+UUID.randomUUID().toString().substring(0,6)+extension);cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,mime);cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,folder);cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
                android.net.Uri collection=text?android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI:video?android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI:android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                uri=getContentResolver().insert(collection,cv);if(uri==null)throw new IOException("保存先がありません");
                try(OutputStream out=getContentResolver().openOutputStream(uri,"w")){if(out==null)throw new IOException("保存先を開けません");if(in!=null){byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);}else if(text)out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));else if(fallback==null||!fallback.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("PNG書き出し失敗");}
                cv.clear();cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);if(getContentResolver().update(uri,cv,null,null)<1)throw new IOException("保存確定失敗");
                note("作品保存: "+folder);ui(()->{if(!isDestroyed())toast("保存しました · "+folder);});
            }catch(Exception ex){if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}note("作品保存失敗: "+ex.getClass().getSimpleName()+" "+String.valueOf(ex.getMessage()));ui(()->{if(!isDestroyed())toast("保存失敗 · "+String.valueOf(ex.getMessage()));});}
        });}catch(java.util.concurrent.RejectedExecutionException ex){if(source!=null)try{source.close();}catch(IOException ignored){}toast("保存できませんでした");}
    }
    private void conversationReset(){while(conversation.length()>0)conversation.remove(conversation.length()-1);chatModel="";chatSystem="";chatHistory.setText("");chatHistory.setVisibility(View.GONE);}
    private void deliverText(long gen,String value){ui(()->{if(gen!=generation||deliveredGen==gen)return;deliveredGen=gen;output.setText(value);if(chatPending){try{conversation.put(obj("role","user","content",pendingPrompt));conversation.put(obj("role","assistant","content",value));while(conversation.length()>20){conversation.remove(0);conversation.remove(0);}StringBuilder sb=new StringBuilder();for(int n=0;n<conversation.length()-1;n++){JSONObject m=conversation.getJSONObject(n);sb.append(m.optString("role").equals("user")?"あなた\n":"AI\n").append(m.optString("content")).append("\n\n");}chatHistory.setText(sb.toString().trim());chatHistory.setVisibility(View.VISIBLE);chatPending=false;prompt.setText("");}catch(Exception ignored){}}});}
    private void deliverImage(long gen,Bitmap bmp){ui(()->{if(gen!=generation||isBlind(activeWork)||!blindJobId().isEmpty())return;blindCanvas=false;blindCanvasBatch="";output.setText("");image.setImageBitmap(bmp);image.setVisibility(View.VISIBLE);hasImage=true;saveImage.setVisibility(View.VISIBLE);animateImage.setVisibility(View.VISIBLE);refreshCompactImage();});}
    private void ui(Runnable r){runOnUiThread(r);}
    private String compactTraceLog(String value){
        return value.replaceAll("(?m)^[\\t ]*[\\^~]{20,}[\\t ]*\\r?(?:\\n|$)","").replaceAll("(?m)^[\\t ]*(?:exec\\(compile\\(base64\\.b64decode\\(|.*exec\\(compile\\(base64\\.b64decode\\().{200,}$","    [generated source omitted]");
    }
    private String redactLog(String value){
        String s=value==null?"":value;
        String current=token;if(current!=null&&!current.isEmpty())s=s.replace(current,"[REDACTED]");String hf=hfAccess;if(!hf.isEmpty())s=s.replace(hf,"[REDACTED]");
        s=s.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._~+/-]+=*","$1[REDACTED]");
        s=s.replaceAll("\\b(?:hf_[A-Za-z0-9]{12,}|ya29\\.[A-Za-z0-9._-]+)","[REDACTED]");
        return compactTraceLog(s.replaceAll("\\x1B\\[[0-?]*[ -/]*[@-~]",""));
    }
    private void saveLog(){getPreferences(0).edit().putString("savedExecutionLog",logBuffer.toString()).apply();}
    private void note(String s){String safe=redactLog(s);if(safe.trim().isEmpty())return;ui(()->{
        if(logBuffer.length()>0)logBuffer.append('\n');logBuffer.append(safe);
        if(logBuffer.length()>LOG_LIMIT)logBuffer.delete(0,logBuffer.length()-LOG_LIMIT);
        if(dialogLog!=null)dialogLog.setText(logBuffer.toString());
        clock.removeCallbacks(persistLog);clock.postDelayed(persistLog,500);
    });}
    private void copyLogs(){
        if(logBuffer.length()==0){toast("ログはありません");return;}
        android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData data=ClipData.newPlainText("Colab Studio 実行ログ",logBuffer.toString());
        if(Build.VERSION.SDK_INT>=24){PersistableBundle extras=new PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);data.getDescription().setExtras(extras);}
        clipboard.setPrimaryClip(data);toast("ログをコピーしました");
    }
    private void showLogs(){
        LinearLayout content=column();content.setPadding(dp(16),dp(8),dp(16),dp(8));
        LinearLayout actions=row();content.addView(actions);Button copy=button(actions,"全ログをコピー",v->copyLogs());primary(copy);copy.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        Button clear=button(actions,"消去",v->new StudioDialogBuilder(this).setMessage("端末に保存した実行ログを消去しますか？").setNegativeButton("取消",null).setPositiveButton("消去",(d,w)->{logBuffer.setLength(0);saveLog();if(dialogLog!=null)dialogLog.setText("");}).show());clear.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        caption(content,"直近10万文字を端末内に保存");
        ScrollView scroll=new ScrollView(this);int viewHeight=Math.min(dp(400),getResources().getDisplayMetrics().heightPixels/2);content.addView(scroll,new LinearLayout.LayoutParams(-1,viewHeight));
        TextView viewer=new TextView(this);viewer.setTextSize(12);viewer.setTextColor(INK);viewer.setTypeface(Typeface.MONOSPACE);viewer.setTextIsSelectable(true);viewer.setText(logBuffer.toString());scroll.addView(viewer);dialogLog=viewer;
        AlertDialog d=new StudioDialogBuilder(this).setTitle("実行ログ").setView(content).setPositiveButton("閉じる",null).create();d.setOnDismissListener(v->{if(dialogLog==viewer)dialogLog=null;});d.show();scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }
    private String progressBytes(double n){if(n>=1e9)return String.format(Locale.US,"%.2f GB",n/1e9);if(n>=1e6)return String.format(Locale.US,"%.1f MB",n/1e6);if(n>=1e3)return String.format(Locale.US,"%.1f KB",n/1e3);return String.format(Locale.US,"%.0f B",n);}
    private void renderLoadProgress(){
        if(loadProgressBar==null||loadProgressDetail==null)return;
        boolean show=executing&&imageMode&&!videoJob&&specialJob.isEmpty();visibilityIfChanged(loadProgressBar,show?View.VISIBLE:View.GONE);visibilityIfChanged(loadProgressDetail,show?View.VISIBLE:View.GONE);if(!show)return;
        long now=SystemClock.elapsedRealtime(),seconds=Math.max(0,now-loadStageAt)/1000;boolean known=loadPercent>=0&&loadSampleAt>0&&now-loadSampleAt<20000;
        if(loadProgressBar.isIndeterminate()==known)loadProgressBar.setIndeterminate(!known);
        if(known&&loadProgressBar.getProgress()!=loadPercent)loadProgressBar.setProgress(loadPercent);
        String elapsed=String.format(Locale.US,"%d:%02d",seconds/60,seconds%60);
        textIfChanged(loadProgressDetail,(loadDetail.isEmpty()?"経過 "+elapsed:loadDetail+" · 経過 "+elapsed+(known?"":" · 更新待ち")));
    }
    private void receiveLoadProgress(long gen,String line){
        try{JSONObject v=new JSONObject(line.substring("STUDIO_LOAD_PROGRESS:".length()));String label=v.optString("label");double done=v.optDouble("done",0),total=v.optDouble("total",0),rate=v.optDouble("rate",0);if(!Double.isFinite(done)||!Double.isFinite(total)||total<=0||done<0)return;
            boolean bytes="B".equals(v.optString("unit"));int percent=(int)Math.round(1000*Math.min(1,done/total));String amount=bytes?progressBytes(done)+" / "+progressBytes(total):String.format(Locale.US,"%.0f / %.0f",done,total);String speed=bytes&&Double.isFinite(rate)&&rate>0?" · "+progressBytes(rate)+"/s":"";String detail=label+" · "+amount+speed+" · "+(percent/10)+"%";
            ui(()->{if(!active(gen))return;loadPercent=percent;loadSampleAt=SystemClock.elapsedRealtime();loadDetail=detail;renderLoadProgress();updateGenerationNotification(loadStage+" · "+detail);});
        }catch(Exception ignored){}
    }
    private void state(String s){ui(()->{if(!s.equals(loadStage)){loadStage=s;loadStageAt=SystemClock.elapsedRealtime();loadSampleAt=0;loadDetail="";loadPercent=-1;}renderLoadProgress();status.setText(s);updateGenerationNotification(s);if(imageFooterStatus!=null){imageFooterStatus.setText(s+(draftEditableDuringGeneration()?" · 次回の設定を編集できます":""));imageFooterStatus.setVisibility(executing||busy||s.contains("失敗")||s.contains("エラー")||s.contains("未確認")?View.VISIBLE:View.GONE);}if(phase!=null)phase.setVisibility(View.GONE);refreshRuntimeInfo();});}
    private void update(){ui(()->{boolean idle=!busy&&!executing&&!authPending&&!gpuDialog&&!storageBusy,auth=!token.isEmpty();enabled(connect,idle||resultAuthNeeded&&!authPending&&!busy);connect.setVisibility(auth&&!resultAuthNeeded?View.GONE:View.VISIBLE);if(recoverButton!=null){visibilityIfChanged(recoverButton,!runtime.isEmpty()&&(resultAuthNeeded||!getPreferences(0).getString(PENDING,"").isEmpty())?View.VISIBLE:View.GONE);enabled(recoverButton,!busy&&!authPending);}if(abandonRecoveryButton!=null){visibilityIfChanged(abandonRecoveryButton,executing&&(recoveryNotice||fastResultSignal)?View.VISIBLE:View.GONE);enabled(abandonRecoveryButton,!imageInterruptRequested);}if(gpuRetryStop!=null){visibilityIfChanged(gpuRetryStop,gpuRetryActive?View.VISIBLE:View.GONE);enabled(gpuRetryStop,gpuRetryActive&&!gpuRetryCancelled);}if(kernelResetButton!=null){boolean known=!runtime.isEmpty()&&!kernel.isEmpty()&&runtime.equals(kernelRuntime);visibilityIfChanged(kernelResetButton,known?View.VISIBLE:View.GONE);enabled(kernelResetButton,known&&idle&&auth&&!uncertain&&getPreferences(0).getString(PENDING,"").isEmpty());}enabled(refresh,idle&&auth);enabled(create,idle&&auth&&runtime.isEmpty()&&!specs.isEmpty());create.setVisibility(auth&&runtime.isEmpty()?View.VISIBLE:View.GONE);enabled(release,!busy&&auth&&!runtime.isEmpty());release.setVisibility(!runtime.isEmpty()&&auth?View.VISIBLE:View.GONE);enabled(test,idle&&auth&&!runtime.isEmpty()&&!uncertain);enabled(text,idle);enabled(picture,idle);if(blindSwitch!=null)enabled(blindSwitch,idle||draftEditableDuringGeneration());refreshBlindControls();if(compactPrompt!=null){boolean edit=idle||draftEditableDuringGeneration();enabled(compactPrompt,edit);enabled(compactModel,edit);enabled(compactOptions,edit);enabled(compactEdit,idle);for(View v:studioMutable){v.setEnabled(edit);v.setAlpha(edit?1f:.55f);}boolean generating=executing&&imageMode&&!videoJob&&specialJob.isEmpty();picture.setVisibility(generating?View.GONE:imageMode?View.VISIBLE:View.GONE);if(imageFooterStatus!=null)imageFooterStatus.setVisibility(generating||busy||status.getText().toString().contains("失敗")||status.getText().toString().contains("エラー")?View.VISIBLE:View.GONE);}if(imageConfigButton!=null){imageStop.setVisibility(executing&&imageMode&&!videoJob&&specialJob.isEmpty()?View.VISIBLE:View.GONE);enabled(imageStop,executing&&!imageInterruptRequested);enabled(imageConfigButton,idle);enabled(imageRatioButton,idle);enabled(imageCountButton,idle);enabled(imageFavorite,hasImage);enabled(imageEditButton,idle);enabled(imageMore,hasImage);enabled(saveImage,hasImage);enabled(restoreImageButton,idle);enabled(variationButton,idle);}enabled(homeConnect,idle);enabled(modelPicker,idle);prompt.setEnabled(idle||draftEditableDuringGeneration());enabled(quickGpu,(!busy||gpuRetryActive)&&!authPending);if(driveConnect!=null){driveConnect.setText(driveReady()?"Drive接続済み":"Driveに接続");enabled(driveConnect,idle);storageCancel.setVisibility(storageCall!=null?View.VISIBLE:View.GONE);}if(videoGenerate!=null){enabled(videoGenerate,idle);enabled(videoType,idle);enabled(videoModelButton,idle);enabled(videoImageButton,idle);enabled(animateImage,idle&&hasImage);}refreshRuntimeInfo();renderBalance();});}
    private String certificateSha1(){
        try{
            android.content.pm.Signature[] sig=getPackageManager().getPackageInfo(getPackageName(),android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            byte[] digest=java.security.MessageDigest.getInstance("SHA-1").digest(sig[0].toByteArray());
            StringBuilder s=new StringBuilder();
            for(byte n:digest){if(s.length()>0)s.append(":");s.append(String.format(java.util.Locale.US,"%02X",n&255));}
            return s.toString();
        }catch(Exception e){return "取得失敗";}
    }
    private void authError(String message){if(executing&&resultAuthNeeded){authPending=false;note("結果回収の再認証: "+message);state("結果取得に再認証が必要 · GPU管理から再試行");update();return;}stopTransfer();
        authPending=false;queuedCode=null;chatPending=false;state("Google認可未完了");note(message);update();
        if(!isFinishing())new StudioDialogBuilder(this).setTitle("Google認可を完了できませんでした").setMessage(message+"\n\nエラー番号が10の場合はOAuthクライアント登録とAPK署名を確認してください。トークンやパスワードの共有は不要です。").setPositiveButton("閉じる",null).show();
    }
    private String authCode(Exception e){
        if(e instanceof com.google.android.gms.common.api.ApiException){
            int code=((com.google.android.gms.common.api.ApiException)e).getStatusCode();
            return "Google Play services: "+code+" ("+com.google.android.gms.common.api.CommonStatusCodes.getStatusCodeString(code)+")";
        }
        return e.getClass().getSimpleName();
    }
    private void authorize(){
        if(authPending||busy||executing&&!resultAuthNeeded)return;
        authPending=true;state("Google認可を開始…");update();
        try{
            AuthorizationRequest req=AuthorizationRequest.builder().setRequestedScopes(Arrays.asList(new Scope(SCOPE),new Scope(EMAIL_SCOPE))).build();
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
        if(req==REFERENCE_PICK){if(res==RESULT_OK&&data!=null&&data.getData()!=null)loadReference(data.getData());return;}
        if(req==IMAGE_PICK){if(res==RESULT_OK&&data!=null&&data.getData()!=null)loadImageSource(data.getData());return;}
        if(req==VIDEO_PICK){if(res==RESULT_OK&&data!=null&&data.getData()!=null)loadVideoSource(data.getData());return;}
        if(req==SAVE_CHECKPOINT||req==OPEN_CHECKPOINT){handleCheckpointResult(req,res,data);return;}
        if(req==102){if(res!=RESULT_OK||data==null){driveAuthError("Drive認可がキャンセルされました");return;}try{acceptDrive(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data));}catch(Exception e){driveAuthError("Drive認可結果を取得できません");}return;}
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
        token=r.getAccessToken()==null?"":r.getAccessToken();resetBalance();
        if(token.isEmpty()){authError("アクセストークンが返りませんでした");return;}
        if(executing&&resultAuthNeeded){resultAuthNeeded=false;lastResultError="";pollConnection=null;pollTarget="";note("結果回収の再認証成功 · 同じランタイムを再取得");state("再認証済み · 保存済み結果を回収中…");update();loadBalance(false);return;}state("接続中…");note("Google認可成功。Colab APIへ接続します。");update();loadBalance(false);loadSpecs();
    }
    private void saveProject(){quota=project.getText().toString().trim();if(quota.isEmpty())quota=DEFAULT_PROJECT;getPreferences(0).edit().putString("project",quota).apply();}
    private void remember(String r){if(!r.equals(runtime))driveReadyRuntime="";runtime=r;getPreferences(0).edit().putString("runtime",r).commit();}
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
            raw=raw.trim();if(raw.startsWith(")]}'")){int nl=raw.indexOf('\n');raw=nl>=0?raw.substring(nl+1).trim():raw.substring(4).trim();}return raw.isEmpty()?new JSONObject():new JSONObject(raw);
        }
    }
    private JSONObject api(String method,String path,JSONObject body)throws Exception{
        Request.Builder b=new Request.Builder().url(API+path).header("Authorization","Bearer "+token);
        if(!quota.isEmpty())b.header("X-Goog-User-Project",quota);
        return request(b,method,body);
    }
    private JSONObject tunnel(HttpUrl url,String method,String xsrf)throws Exception{
        Request.Builder b=new Request.Builder().url(url).header("Authorization","Bearer "+token).header("Accept","application/json").header("X-Colab-Client-Agent","colab-cli");
        if(xsrf!=null)b.header("X-Goog-Colab-Token",xsrf);
        return request(b,method,null);
    }
    private boolean isSession(String name){return name.startsWith("session/");}
    private HttpUrl sessionAssignUrl(String name)throws IOException{
        if(!isSession(name)||sessionGpu.isEmpty())throw new IOException("Session metadata missing");
        String id=name.substring(8);String nbh=id.replace('-','_');while(nbh.length()<44)nbh+=".";
        HttpUrl.Builder b=HttpUrl.get("https://colab.research.google.com/tun/m/assign").newBuilder().addQueryParameter("authuser","0").addQueryParameter("nbh",nbh).addQueryParameter("variant","GPU").addQueryParameter("accelerator",sessionGpu);
        if("SHAPE_HIGHMEM".equals(sessionShape))b.addQueryParameter("shape","hm");
        return b.build();
    }
    private JSONObject lookupSession(String name)throws Exception{return tunnel(sessionAssignUrl(name),"GET",null);}
    private JSONObject connectionFor(String name)throws Exception{
        if(!isSession(name))return api("GET","/v1beta/"+name,null).getJSONObject("connectionInfo");
        JSONObject r=lookupSession(name);JSONObject conn=r.optJSONObject("runtimeProxyInfo");
        if(conn==null||r.optString("endpoint").isEmpty())throw new IOException("Session not assigned");
        conn.put("endpoint",r.optString("endpoint"));return conn;
    }
    private boolean transientAssignment(Exception e){
        String s=String.valueOf(e.getMessage());
        return e instanceof java.net.SocketTimeoutException||s.startsWith("HTTP 502")||s.startsWith("HTTP 503")||s.startsWith("HTTP 504");
    }
    private boolean assignedSession(JSONObject r){return r.optJSONObject("runtimeProxyInfo")!=null&&!r.optString("endpoint").isEmpty();}
    private void createSession(String name)throws Exception{
        // Reconcile the SAME notebook identity before any retry. Never allocate a second identity automatically.
        for(int attempt=0;attempt<3;attempt++){
            try{
                note("セッション状態確認 GET · "+(attempt+1)+"/3");
                JSONObject r=lookupSession(name);
                if(!assignedSession(r)){
                    String xsrf=r.optString("token");if(xsrf.isEmpty())throw new IOException("Session authorization missing");
                    note("GPU割り当て POST · "+(attempt+1)+"/3");
                    r=tunnel(sessionAssignUrl(name),"POST",xsrf);
                }
                if(!assignedSession(r))throw new IOException("Session assignment not confirmed");
                note("Colab session assigned");return;
            }catch(Exception e){
                if(!transientAssignment(e))throw e;
                note("GPU接続一時エラー: "+String.valueOf(e.getMessage()));
                if(attempt==2){
                    try{if(assignedSession(lookupSession(name))){note("割り当て済みセッションを回収しました");return;}}catch(Exception check){note("最終割り当て確認: "+check.getClass().getSimpleName());}
                    throw e;
                }
                int delay=10*(1<<attempt);
                state("GPU割り当て再試行 "+(attempt+1)+"/2（"+delay+"秒後）");
                Thread.sleep(delay*1000L);
            }
        }
    }
    private void releaseSession(String name)throws Exception{
        JSONObject r=lookupSession(name);String endpoint=r.optString("endpoint");
        if(endpoint.isEmpty()){
            // No assignment is visible for this notebook identity. Do not delete other sessions.
            if(r.has("token")){note("このセッションIDに割り当て済みGPUは見つかりませんでした。");return;}
            throw new IOException("Session status unknown");
        }
        HttpUrl url=HttpUrl.get("https://colab.research.google.com/tun/m/unassign/").newBuilder().addPathSegment(endpoint).addQueryParameter("authuser","0").build();
        JSONObject prep=tunnel(url,"GET",null);String xsrf=prep.optString("token");if(xsrf.isEmpty())throw new IOException("Session release authorization missing");
        tunnel(url,"POST",xsrf);
    }
    private static class OperationFailed extends IOException { final int code; OperationFailed(int code,String message){super(message);this.code=code;} }
    private JSONObject waitOp(JSONObject op)throws Exception{
        for(int i=0;i<180;i++){
            if(op.optBoolean("done")){
                if(op.has("error")){JSONObject e=op.getJSONObject("error");throw new OperationFailed(e.optInt("code",-1),e.optString("message","Operation failed"));}
                return op.optJSONObject("response")==null?new JSONObject():op.getJSONObject("response");
            }
            String name=op.getString("name");if(!name.startsWith("operations/"))throw new IOException("Invalid operation name");
            Thread.sleep(2000);op=api("GET","/v1/"+name,null);
        }
        throw new IOException("操作確認がタイムアウト。ランタイム名を保持しました。再確認または解放してください。");
    }
    interface Job{void run()throws Exception;}
    private void job(Job j){job(j,null);}
    private void job(Job j,Runnable success){if(busy)return;saveProject();busy=true;update();worker.execute(()->{boolean ok=false;try{j.run();ok=true;}catch(Exception e){queuedCode=null;chatPending=false;ui(()->stopTransfer());note(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());String detail=e.getMessage()==null?"":e.getMessage();String lower=detail.toLowerCase(Locale.US);state(e instanceof java.net.UnknownHostException||lower.contains("unable to resolve host")?"通信エラー · DNS / ネット接続を確認":(lower.contains("resource_exhausted")||transientAssignment(e))?"GPU確保失敗 · T4か公式Colabで確認":"エラー · 実行ログを確認");}finally{busy=false;update();if(ok&&success!=null)ui(success);}});}
    private void loadSpecs(){
        if(token.isEmpty()){note("先に認可してください");return;}
        job(()->{
            JSONObject sub=api("GET","/v1beta/subscription",null);plan=sub.optString("tier").replace("SUBSCRIPTION_TIER_","");note("Subscription: "+sub.optString("tier"));
            JSONArray arr=api("GET","/v1beta/runtimespecs",null).getJSONArray("runtimeSpecs");
            ArrayList<JSONObject> found=new ArrayList<>();ArrayList<String> names=new ArrayList<>();
            for(int i=0;i<arr.length();i++){JSONObject item=arr.getJSONObject(i), key=item.getJSONObject("key");if(item.optBoolean("eligible")&&"VARIANT_GPU".equals(key.optString("variant"))){found.add(key);names.add(key.optString("accelerator")+" / "+key.optString("shape"));}}
            ui(()->{specs.clear();specs.addAll(found);gpu.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,names));int selected=names.indexOf("T4 / SHAPE_STANDARD");if(selected>=0)gpu.setSelection(selected);update();});
            state(found.isEmpty()?"利用可能なGPUなし":"ログイン済み");
            if(!runtime.isEmpty()){try{connectionFor(runtime);uncertain=false;state("GPU接続済み");}catch(IOException e){note("前回のランタイム: "+e.getMessage());if(!isSession(runtime)&&e.getMessage().startsWith("HTTP 404")){remember("");uncertain=false;kernel="";kernelRuntime="";activeGpu="";runtimeStart=0;}else{uncertain=true;throw e;}}}
        },()->{if(resumePending())return;if(!runtime.isEmpty()&&!uncertain&&!executing)armIdle();if(queuedCode!=null){String code=queuedCode;queuedCode=null;if(specs.isEmpty()&&runtime.isEmpty()){chatPending=false;stopTransfer();toast("利用可能なGPUがありません");return;}launchGeneration(code);}});
    }
    private void chooseConnectionMode(){
        if(!runtime.isEmpty()||busy||executing)return;
        new StudioDialogBuilder(this).setTitle("GPU接続方式").setSingleChoiceItems(new String[]{"公開API（従来方式）","Colabセッション（試験対応）"},useSessionApi?1:0,(d,i)->{useSessionApi=i==1;getPreferences(0).edit().putBoolean("useSessionApi",useSessionApi).apply();refreshRuntimeInfo();d.dismiss();}).setNegativeButton("取消",null).show();
    }
    private void createRuntime(){chooseGpu(null);}
    private void launchGeneration(String code){
        if(busy||executing||gpuDialog)return;
        if(!code.startsWith("# STUDIO_UPSCALE")&&"drive".equals(modelSource(selectedGenerationModel()))&&apiDriveSaved(selectedGenerationModel())&&!directDriveReady()){chatPending=false;toast("保存済みモデルを使うにはDriveに再接続してください");showPage("library");authorizeDrive(null);return;}
        if(uncertain){chatPending=false;stopTransfer();toast("GPUを解放してから再試行してください");showPage("runtime");return;}
        if(token.isEmpty()||(runtime.isEmpty()&&specs.isEmpty())){
            queuedCode=code;
            if(token.isEmpty())authorize();else loadSpecs();
            return;
        }
        if(runtime.isEmpty())chooseGpu(code);else execute(code,true);
    }
    private void chooseGpu(String code){
        if(busy||executing||gpuDialog||storageBusy||!runtime.isEmpty())return;
        if(token.isEmpty()){authorize();return;}
        if(specs.isEmpty()){chatPending=false;stopTransfer();toast("利用可能なGPUがありません");return;}
        boolean publicApi=!useSessionApi;
        LinearLayout body=column();body.setPadding(dp(20),dp(8),dp(20),dp(12));
        RadioGroup modes=new RadioGroup(this);modes.setOrientation(RadioGroup.VERTICAL);body.addView(modes);
        String[] labels={"自動選択","指定GPU · 1回だけ","指定GPU · 接続まで再試行"};
        String[] details={"優先順: "+String.join(" → ",gpuOrder()),"選んだGPUだけを1回試します。","空きが出るまで同じGPUを再試行。接続時に通知します。"};
        int[] ids=new int[3];
        for(int i=0;i<3;i++){if(!publicApi&&i!=1)continue;RadioButton choice=new RadioButton(this);ids[i]=View.generateViewId();choice.setId(ids[i]);choice.setText(labels[i]);choice.setTextSize(15);choice.setTextColor(INK);choice.setButtonTintList(android.content.res.ColorStateList.valueOf(pageColor("runtime")));choice.setMinHeight(dp(44));modes.addView(choice,new RadioGroup.LayoutParams(-1,-2));}
        TextView hint=caption(body,"");studioGap(body,8);
        LinearLayout targetBox=column();body.addView(targetBox);caption(targetBox,"GPUを指定");
        Spinner targetPicker=new Spinner(this);ArrayList<String> targetNames=new ArrayList<>();int initial=Math.max(0,gpu.getSelectedItemPosition());String preferred=getPreferences(0).getString("gpuTarget.v2","");
        for(int i=0;i<specs.size();i++){JSONObject spec=specs.get(i);String key=spec.optString("accelerator")+" / "+spec.optString("shape");targetNames.add(spec.optString("accelerator")+("SHAPE_HIGHMEM".equals(spec.optString("shape"))?" · High RAM":""));if(key.equals(preferred))initial=i;}
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,targetNames);targetPicker.setAdapter(adapter);targetPicker.setSelection(Math.min(initial,specs.size()-1));targetBox.addView(targetPicker,new LinearLayout.LayoutParams(-1,dp(52)));
        int[] mode={publicApi?Math.max(0,Math.min(2,getPreferences(0).getInt("gpuConnectMode.v2",getPreferences(0).getBoolean("autoGpuPreferred",true)?0:1))):1};
        Runnable refreshMode=()->{hint.setText(details[mode[0]]+(mode[0]==2?"\n混雑時は30〜120秒間隔で再試行。GPU管理から停止できます。":""));targetBox.setVisibility(mode[0]==0?View.GONE:View.VISIBLE);};
        modes.setOnCheckedChangeListener((group,id)->{for(int i=0;i<ids.length;i++)if(ids[i]!=0&&ids[i]==id){mode[0]=i;break;}refreshMode.run();});modes.check(ids[mode[0]]);refreshMode.run();
        if(!publicApi)caption(body,"継続再試行は公開API方式で利用できます。");
        gpuDialog=true;update();
        AlertDialog d=new StudioDialogBuilder(this).setTitle("GPU接続モード").setView(body).setNegativeButton("取消",(dlg,w)->{chatPending=false;stopTransfer();}).setPositiveButton(code==null?"起動":"起動して生成",(dlg,w)->{
            gpuDialog=false;int idx=mode[0]==0?-1:targetPicker.getSelectedItemPosition();boolean repeat=mode[0]==2&&publicApi;
            if(idx>=0){gpu.setSelection(idx);JSONObject spec=specs.get(idx);getPreferences(0).edit().putString("gpuTarget.v2",spec.optString("accelerator")+" / "+spec.optString("shape")).apply();}
            if(publicApi)getPreferences(0).edit().putInt("gpuConnectMode.v2",mode[0]).putBoolean("autoGpuPreferred",idx<0).apply();
            if(repeat&&!notificationAllowed()){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},242);}else toast("接続通知を受けるにはAndroidの通知を許可してください");}
            startRuntime(idx,code,repeat);
        }).create();
        d.setOnCancelListener(dlg->{chatPending=false;stopTransfer();});d.setOnDismissListener(dlg->{gpuDialog=false;update();});d.show();
    }
    private ArrayList<JSONObject> gpuCandidates(int idx){
        ArrayList<JSONObject> candidates=new ArrayList<>();
        if(idx>=0&&idx<specs.size()){candidates.add(specs.get(idx));return candidates;}
        // Only one standard shape for each accelerator. Do not silently fall back to CPU.
        for(String preferred:gpuOrder()){
            for(JSONObject spec:specs)if(preferred.equals(spec.optString("accelerator"))&&"SHAPE_STANDARD".equals(spec.optString("shape"))){candidates.add(spec);break;}
        }
        return candidates;
    }
    private boolean confirmedCapacityFailure(Exception e){
        if(!(e instanceof OperationFailed))return false;
        OperationFailed op=(OperationFailed)e;
        return op.code==8||String.valueOf(op.getMessage()).toLowerCase(Locale.US).contains("resource_exhausted");
    }
    private void cleanupFailedPublicAssignment()throws Exception{
        String target=runtime;
        // Only called after the creation operation has reported a terminal capacity failure.
        // If a runtime is visible, delete only this app's own runtime before proceeding.
        try{
            api("GET","/v1beta/"+target,null);
            JSONObject op=api("DELETE","/v1beta/"+target,null);
            if(op.has("name")||op.has("done"))waitOp(op);
            try{api("GET","/v1beta/"+target,null);throw new IOException("旧ランタイムの解放が未確認です");}
            catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;}
        }catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;}
        remember("");uncertain=false;activeGpu="";runtimeStart=0;kernel="";kernelRuntime="";
        getPreferences(0).edit().remove("runtimeStart").remove("activeGpu").apply();
        note("割り当て失敗したランタイムの不在を確認: "+target);
    }
    private boolean retryableGpuCapacity(Exception e){
        if(!confirmedCapacityFailure(e))return false;
        String m=String.valueOf(e.getMessage()).toLowerCase(Locale.US);
        if(m.matches("(?s).*(quota|rate.limit|too many|daily.limit|usage.limit|compute.units|insufficient.balance|billing|subscription|permission|not.eligible).*"))return false;
        return m.contains("assignwithretry")||m.contains("capacity")||m.contains("unavailable")||m.contains("no available")||m.contains("no gpu")||m.contains("context deadline exceeded");
    }
    private void cancelGpuRetry(){if(!gpuRetryActive||gpuRetryCancelled)return;gpuRetryCancelled=true;state("GPU再試行を停止中 · 割り当て確認後に終了");update();}
    private void waitGpuRetry(int attempt)throws InterruptedException{
        int delay=Math.min(120,30*Math.max(1,attempt));
        for(int left=delay;left>0&&!gpuRetryCancelled&&!isDestroyed();left--){if(left==delay||left%10==0)state(gpuRetryTarget+" 待機中 · "+attempt+"回試行 · 次回まで"+left+"秒");Thread.sleep(1000);}
    }
    private void startRuntime(int idx,String code,boolean repeat){
        if(idx<-1||idx>=specs.size()||!runtime.isEmpty()||busy||idx==-1&&useSessionApi)return;
        ArrayList<JSONObject> candidates=gpuCandidates(idx);
        if(candidates.isEmpty()){chatPending=false;toast("自動選択できるGPUがありません");return;}
        boolean automatic=idx==-1,sessionMode=useSessionApi,repeatGpu=repeat&&idx>=0&&!sessionMode;
        gpuRetryCancelled=false;gpuRetryActive=repeatGpu;gpuRetryTarget=repeatGpu?candidates.get(0).optString("accelerator")+("SHAPE_HIGHMEM".equals(candidates.get(0).optString("shape"))?" · High RAM":""):"";
        beginTransfer();job(()->{try{
            for(int attempt=0;repeatGpu||attempt<candidates.size();attempt++){
                if(repeatGpu&&(gpuRetryCancelled||isDestroyed()))return;
                JSONObject spec=candidates.get(repeatGpu?0:attempt);String selectedGpu=spec.optString("accelerator")+" / "+spec.optString("shape");
                String id="studio-"+UUID.randomUUID().toString().substring(0,12);
                if(sessionMode){sessionGpu=spec.optString("accelerator");sessionShape=spec.optString("shape");getPreferences(0).edit().putString("sessionGpu",sessionGpu).putString("sessionShape",sessionShape).commit();remember("session/"+UUID.randomUUID());}else remember("runtimes/"+id);
                note("GPU request: "+selectedGpu+" | "+(isSession(runtime)?"session":"public")+(repeatGpu?" | repeat "+(attempt+1):automatic?" | auto "+(attempt+1)+"/"+candidates.size():""));
                state("GPU起動中 · "+spec.optString("accelerator")+(repeatGpu?" · "+(attempt+1)+"回目":automatic?" ("+(attempt+1)+"/"+candidates.size()+")":""));
                try{
                    if(isSession(runtime))createSession(runtime);else{JSONObject result=waitOp(api("POST","/v1beta/runtimes?runtimeId="+id+"&requestId="+UUID.randomUUID(),obj("runtimeSpec",spec)));if(result.has("name"))remember(result.getString("name"));}
                    if(repeatGpu&&(gpuRetryCancelled||isDestroyed())){cleanupFailedPublicAssignment();return;}activeGpu=selectedGpu;runtimeStart=System.currentTimeMillis();getPreferences(0).edit().putLong("runtimeStart",runtimeStart).putString("activeGpu",activeGpu).apply();uncertain=false;state("GPU接続済み · "+spec.optString("accelerator"));note("Runtime: "+runtime);return;
                }catch(Exception e){
                    uncertain=true;
                    if((automatic&&confirmedCapacityFailure(e))||(repeatGpu&&retryableGpuCapacity(e))){
                        note("GPU割り当て失敗: "+selectedGpu+" · "+String.valueOf(e.getMessage()));
                        cleanupFailedPublicAssignment();
                        if(repeatGpu){if(gpuRetryCancelled||isDestroyed())return;waitGpuRetry(attempt+1);continue;}
                        if(attempt+1<candidates.size()){state("GPU自動切替 · "+candidates.get(attempt+1).optString("accelerator"));continue;}
                        throw new IOException("resource_exhausted: 自動選択したGPUを確保できませんでした",e);
                    }
                    note("起動未確認。GPUの解放を確認してください。");
                    if(String.valueOf(e.getMessage()).toLowerCase(Locale.US).contains("resource_exhausted"))note("GPUの割り当てに失敗しました。解放後、別のGPUを選択してください。");
                    throw e;
                }
            }
        }finally{gpuRetryActive=false;}
        },()->{
            if(repeatGpu&&gpuRetryCancelled){chatPending=false;queuedCode=null;if(!runtime.isEmpty()&&!uncertain){releaseRuntime();return;}stopTransfer();state("GPU再試行を停止しました");update();return;}
            if(runtime.isEmpty()||uncertain){stopTransfer();return;}
            if(repeatGpu)postGpuConnected(activeGpu,code!=null);
            loadBalance(false);if(code!=null)execute(code,true);else armIdle();
        });
    }
    private synchronized void releaseRuntime(){
        if(runtime.isEmpty()||busy||token.isEmpty())return;
        idleSince=0;autoReleaseBlocked=true;generation++;queuedCode=null;chatPending=false;clearPending();if(socket!=null){socket.cancel();socket=null;}executing=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        job(()->{String name=runtime;state("解放中…");try{if(isSession(name))releaseSession(name);else{JSONObject op=api("DELETE","/v1beta/"+name,null);if(op.has("name")||op.has("done"))waitOp(op);}}catch(IOException e){if(isSession(name)||!e.getMessage().startsWith("HTTP 404"))throw e;}remember("");kernel="";kernelRuntime="";uncertain=false;activeGpu="";runtimeStart=0;getPreferences(0).edit().remove("runtimeStart").remove("activeGpu").apply();state("ランタイム解放済み");note("Released: "+name);},()->{stopTransfer();refreshAfterWork();});
    }
    private Request.Builder proxy(JSONObject c,String path)throws Exception{
        String base=c.getString("url");if(!base.startsWith("https://"))throw new IOException("Invalid runtime URL");
        return new Request.Builder().url(base.replaceAll("/+$","")+path).header("X-Colab-Runtime-Proxy-Token",c.getString("token"));
    }
    private void execute(String code){execute(code,false);}
    private boolean active(long gen){return gen==generation&&executing&&!isDestroyed();}
    private synchronized boolean finish(long gen,String s){
        if(!active(gen))return false;
        executing=false;resultAuthNeeded=false;imageInterruptReady=false;imageInterruptRequested=false;ScheduledFuture<?> poll=resultPoll;if(poll!=null)poll.cancel(false);resultPoll=null;
        if(!s.startsWith("結果未確認"))clearPending();
        ui(()->{if(gen!=generation)return;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);state(s);update();if(activeWork!=null)postGenerationResult(s);if(isBlind(activeWork))finishBlindUi(activeWork.optString("id"));refreshAfterWork();if(uncertain||!getPreferences(0).getString(PENDING,"").isEmpty()){stopTransfer();return;}armIdle();if(releasePolicy==0&&(s.startsWith("実行完了")||s.startsWith("画像生成完了")||s.startsWith("動画生成完了")||s.startsWith("モデル保存完了")||s.startsWith("実行失敗")))clock.postDelayed(()->{if(gen==generation&&!executing&&!busy&&!runtime.isEmpty()&&releasePolicy==0)releaseRuntime();},1200);});
        return true;
    }
    public static class TransferService extends Service {
        private static final String CHANNEL="studio_generation";
        @Override public IBinder onBind(Intent intent){return null;}
        @Override public int onStartCommand(Intent intent,int flags,int startId){
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"生成処理",NotificationManager.IMPORTANCE_LOW));
            Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi=PendingIntent.getActivity(this,24,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Colab Studio").setContentText("GPU接続・生成・自動解放を管理中").setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(24,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(24,n);
            return START_NOT_STICKY;
        }
        @Override public void onTimeout(int startId,int fgsType){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    }
    private static final String RESULT_CHANNEL="studio_results_v1";
    private boolean notificationAllowed(){return (Build.VERSION.SDK_INT<33||checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED)&&getSystemService(NotificationManager.class).areNotificationsEnabled();}
    private void showNotificationDiagnostics(){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("studio_generation","生成処理",NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(RESULT_CHANNEL,"生成完了・失敗",NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel work=nm.getNotificationChannel("studio_generation"),result=nm.getNotificationChannel(RESULT_CHANNEL);
        String detail="通知権限："+(notificationAllowed()?"許可済み":"無効")+"\n生成中："+(work!=null&&work.getImportance()!=NotificationManager.IMPORTANCE_NONE?"有効":"無効")+"\n生成完了・失敗："+(result!=null&&result.getImportance()!=NotificationManager.IMPORTANCE_NONE?"有効":"無効");
        LinearLayout body=column();body.setPadding(dp(18),dp(6),dp(18),dp(8));studioText(body,detail,14,INK,false);studioGap(body,12);
        Button testNotice=button(body,"テスト通知を送る（CU不要）",v->{if(!notificationAllowed()||result==null||result.getImportance()==NotificationManager.IMPORTANCE_NONE){toast("端末の通知設定を確認してください");return;}try{Notification n=new Notification.Builder(this,RESULT_CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Colab Studio · テスト通知").setContentText("通知の動作確認").setContentIntent(notificationIntent(false)).setAutoCancel(true).build();nm.notify(26,n);toast("通知欄を確認してください");}catch(Exception e){toast("通知テスト失敗");}});accent(testNotice,PURPLE);
        button(body,"Androidの通知設定",v->startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName())));
        new StudioDialogBuilder(this).setTitle("通知の設定・テスト").setView(body).setPositiveButton("閉じる",null).show();
    }
    private PendingIntent notificationIntent(boolean result){Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);if(result)open.putExtra("studio_notification_result",true);return PendingIntent.getActivity(this,result?25:24,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private void updateGenerationNotification(String text){
        if(!transferRequested||!notificationAllowed())return;long now=SystemClock.elapsedRealtime();if(text.equals(notificationLastText)||now-notificationUpdatedAt<650&&executing)return;notificationLastText=text;notificationUpdatedAt=now;
        try{NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("studio_generation","生成処理",NotificationManager.IMPORTANCE_LOW));Notification n=new Notification.Builder(this,"studio_generation").setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(executing?"Colab Studio · 生成中":"Colab Studio · GPU管理").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(notificationIntent(false)).setOngoing(true).setOnlyAlertOnce(true).setProgress(executing?100:0,0,executing).build();nm.notify(24,n);}catch(Exception ignored){}
    }
    private void postGpuConnected(String gpuName,boolean generateNext){
        if(!notificationAllowed()){note("GPU接続通知: Android通知権限が無効");return;}
        try{NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel(GPU_READY_CHANNEL,"GPU接続成功",NotificationManager.IMPORTANCE_DEFAULT));
            Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("studio_notification_gpu",true);
            PendingIntent pi=PendingIntent.getActivity(this,27,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            String detail=gpuName.replace(" / SHAPE_STANDARD","").replace(" / SHAPE_HIGHMEM"," · High RAM")+(generateNext?" を確保しました。生成を開始します。":" を確保しました。");
            Notification n=new Notification.Builder(this,GPU_READY_CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Colab Studio · GPU接続成功").setContentText(detail).setStyle(new Notification.BigTextStyle().bigText(detail)).setContentIntent(pi).setAutoCancel(true).build();nm.notify(27,n);
        }catch(Exception e){note("GPU接続通知失敗: "+e.getClass().getSimpleName());}
    }
    private void postGenerationResult(String text){
        if(!notificationAllowed())return;try{NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel(RESULT_CHANNEL,"生成完了・失敗",NotificationManager.IMPORTANCE_DEFAULT));boolean ok=text.startsWith("画像生成完了")||text.startsWith("動画生成完了")||text.startsWith("実行完了");Notification n=new Notification.Builder(this,RESULT_CHANNEL).setSmallIcon(ok?android.R.drawable.stat_sys_download_done:android.R.drawable.stat_notify_error).setContentTitle(ok?"Colab Studio · 生成完了":"Colab Studio · 生成結果").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(notificationIntent(true)).setAutoCancel(true).build();nm.notify(25,n);}catch(Exception e){note("通知失敗: "+e.getClass().getSimpleName());}
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){super.onRequestPermissionsResult(code,permissions,results);if(code==241&&notificationGeneratePending){boolean pic=notificationGenerateImage;notificationGeneratePending=false;if(!notificationAllowed())toast("通知は端末設定からいつでも許可できます");generate(pic);}}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);if(intent.getBooleanExtra("studio_notification_gpu",false)){showPage("runtime");intent.removeExtra("studio_notification_gpu");}if(intent.getBooleanExtra("studio_notification_result",false)){showPage("works");intent.removeExtra("studio_notification_result");}}
    private void beginTransfer(){
        if(transferRequested)return;
        try{notificationLastText="";notificationUpdatedAt=0;startForegroundService(new Intent(this,TransferService.class));transferRequested=true;}catch(Exception e){note("バックグラウンド保護開始失敗: "+e.getClass().getSimpleName());}
    }
    private void stopTransfer(){if(transferRequested){transferRequested=false;stopService(new Intent(this,TransferService.class));}}
    private void refreshAfterWork(){
        loadBalance(false);for(long delay:new long[]{15000,45000,90000})clock.postDelayed(()->{if(!isDestroyed()&&!token.isEmpty()&&(foreground||executing))loadBalance(false);},delay);
    }
    private void clearPending(){getPreferences(0).edit().remove(PENDING).commit();pendingBlindId="";}
    private void markPending(String target,String file){
        try{getPreferences(0).edit().putString(PENDING,obj("runtime",target,"kernel",kernel,"file",file,"started",System.currentTimeMillis(),"image",imageMode,"video",videoJob,"special",specialJob,"work",activeWork==null?JSONObject.NULL:activeWork).toString()).commit();pendingBlindId=isBlind(activeWork)?activeWork.optString("id"):"";}catch(Exception e){note("復旧情報の保存失敗");}
    }
    private synchronized boolean resumePending(){
        if(executing||busy||uncertain||token.isEmpty())return false;
        String raw=getPreferences(0).getString(PENDING,"");if(raw.isEmpty())return false;
        try{JSONObject p=new JSONObject(raw);String target=p.getString("runtime"),file=p.getString("file");if(!runtime.equals(target)||runtime.isEmpty()||!file.matches("studio-result-[a-f0-9-]+\\.json")){clearPending();return false;}
            long age=Math.max(0,System.currentTimeMillis()-p.getLong("started"));if(age>TimeUnit.MINUTES.toMillis(p.optBoolean("video")||!p.optString("special").isEmpty()?60:30)){note("以前の生成結果を再確認します。生成要求は再送しません。");age=0;}
            queuedCode=null;chatPending=false;specialJob=p.optString("special");activeWork=p.optJSONObject("work");if(!specialJob.isEmpty())showPage("library");else if(p.optBoolean("video"))openVideo();else openMode(p.optBoolean("image"));if(isBlind(activeWork)){pendingBlindId=activeWork.optString("id");clearForBlindGeneration(pendingBlindId);}videoJob=p.optBoolean("video");String previousKernel=p.optString("kernel");if(previousKernel.matches("[A-Za-z0-9_-]+")){kernel=previousKernel;kernelRuntime=target;}recoveryIdleSince=0;imageInterruptReady=!kernel.isEmpty()&&target.equals(kernelRuntime);imageInterruptRequested=false;beginTransfer();executing=true;resultAuthNeeded=false;lastResultAuthAttempt=0;lastResultErrorAt=0;lastResultError="";recoveryNotice=true;long gen=++generation;state("前回の生成結果を確認中…");update();long start=SystemClock.elapsedRealtime()-age;fastResultSignal=false;pollConnection=null;scheduleResult(gen,target,file,start,0);return true;
        }catch(Exception e){note("前回の生成の復旧情報が壊れています: "+e.getClass().getSimpleName());clearPending();return false;}
    }
    private String persistedCode(String code,String file){
        return "import base64, json, os\n"
            +"studio_result=None\nitems=[]\nimport time\nstudio_job_start=time.monotonic()\n"
            +"try:\n    exec(compile("+pythonText(code)+", '<colab-studio>', 'exec'), globals())\n"
            +"    if studio_result is None: raise RuntimeError('Generation result missing')\n"
            +"except KeyboardInterrupt as studio_error:\n    studio_result={'kind':'images','items':items,'interrupted':True} if items and all(isinstance(x,dict) and 'file' in x and 'seed' in x for x in items) else {'kind':'error','text':'生成を中断しました','traceback':''}\n"
            +"except BaseException as studio_error:\n"
            +"    import traceback\n"
            +"    studio_result={'kind':'error','text':type(studio_error).__name__+': '+str(studio_error),'traceback':traceback.format_exc()[-16000:]}\n"
            +"finally:\n    studio_hf_token=False\n    studio_loading_progress=False\n"
            +"    with open('"+file+".tmp','w',encoding='utf-8') as studio_f: json.dump(studio_result,studio_f,ensure_ascii=False)\n"
            +"    os.replace('"+file+".tmp','"+file+"')\n"
            +"    if studio_result.get('kind')=='images':\n        from IPython.display import display\n        for studio_index,studio_item in enumerate(studio_result.get('items',[])):\n            try:\n                if int(studio_item.get('size',0))<=2097152:\n                    with open(studio_item['file'],'rb') as studio_png: studio_inline=base64.b64encode(studio_png.read()).decode('ascii')\n                    display({'application/vnd.colabstudio.image+json':dict(studio_item,index=studio_index,png=studio_inline)},raw=True)\n            except Exception as studio_inline_error: print('Inline transfer unavailable: '+type(studio_inline_error).__name__,flush=True)\n"
            +"    if studio_result.get('kind')=='error': print('STUDIO_ERROR_JSON:'+json.dumps(studio_result,ensure_ascii=False),flush=True)\n"
            +"    print('STUDIO_RESULT_READY:"+file+"',flush=True)\n"
            +"    print('Python処理時間: %.1f秒'%(time.monotonic()-studio_job_start),flush=True)\n"
            +"if studio_result['kind']=='error': print('STUDIO_ERROR:'+studio_result['text'],flush=True)\n";
    }
    private String dependencyPrelude(){return "import sys, importlib.util, subprocess\nif importlib.util.find_spec('gguf') is None:\n    print('STUDIO_STAGE:GGUFライブラリを事前準備中…',flush=True)\n    subprocess.run([sys.executable,'-m','pip','install','-q','gguf'],check=True)\n    import importlib\n    importlib.invalidate_caches()\n";}
    private String loadingProgressPrelude(){return "import json,time\nstudio_loading_progress=True\ntry:\n    from tqdm.std import tqdm as _studio_tqdm\n    if not hasattr(_studio_tqdm,'_studio_original_update'):\n        _studio_tqdm._studio_original_update=_studio_tqdm.update\n        def _studio_progress_update(self,n=1):\n            result=_studio_tqdm._studio_original_update(self,n)\n            try:\n                if not globals().get('studio_loading_progress',False): return result\n                label=str(getattr(self,'desc','') or '').strip()\n                unit=str(getattr(self,'unit',''))\n                total=getattr(self,'total',None)\n                done=getattr(self,'n',0)\n                if not total or total<=0 or not label: return result\n                if unit!='B' and not any(t in label.lower() for t in ('load','weight','checkpoint','fetch','download','shard','component')): return result\n                now=time.monotonic()\n                if now-getattr(self,'_studio_last_emit',0)<1.0 and done<total: return result\n                self._studio_last_emit=now\n                rate=self.format_dict.get('rate') or 0\n                if not rate and getattr(self,'start_t',None): rate=max(0,done-getattr(self,'initial',0))/max(0.1,self._time()-self.start_t)\n                print('STUDIO_LOAD_PROGRESS:'+json.dumps({'label':label[-100:],'done':float(done),'total':float(total),'unit':unit,'rate':float(rate) if rate and rate>0 else 0},ensure_ascii=False),flush=True)\n            except Exception: pass\n            return result\n        _studio_tqdm.update=_studio_progress_update\nexcept Exception as exc:\n    print('Detailed loading progress unavailable: '+type(exc).__name__,flush=True)\n";}
    private String performancePrelude(){return "import os,sys,time,shutil\nstudio_ram=0\ntry:\n    import psutil\n    studio_ram=psutil.virtual_memory().available\nexcept ImportError:\n    pass\nstudio_cpu=os.cpu_count() or 2\nstudio_disk=shutil.disk_usage(os.path.expanduser('~')).free\nstudio_xet_fast=studio_ram>=16*1024**3 and studio_cpu>=4 and studio_disk>=8*1024**3\nstudio_workers=min(8,max(2,studio_cpu//2)) if studio_ram>=64*1024**3 else min(4,max(2,studio_cpu//2)) if studio_ram>=32*1024**3 else 2 if studio_ram>=24*1024**3 else 0\nif 'huggingface_hub' not in sys.modules and 'hf_xet' not in sys.modules:\n    os.environ.setdefault('HF_XET_HIGH_PERFORMANCE','1' if studio_xet_fast else '0')\nif studio_workers:\n    os.environ.setdefault('HF_ENABLE_PARALLEL_LOADING','YES')\n    os.environ.setdefault('HF_PARALLEL_LOADING_WORKERS',str(studio_workers))\nprint('Loading optimization: RAM %.1f GiB free | CPU %d | Xet high-performance setting %s | parallel workers %s'%(studio_ram/1024**3,studio_cpu,os.environ.get('HF_XET_HIGH_PERFORMANCE','default'),os.environ.get('HF_PARALLEL_LOADING_WORKERS','default')),flush=True)\nstudio_load_start=time.monotonic()\nimport torch,gc\ndef studio_park_models(kind):\n    g=globals()\n    old=g.get('studio_active_kind')\n    if old==kind: return\n    for name in ('pipe','args','inputs','result','generated','conditioning','encoder','studio_sr_source'):\n        if kind=='upscale' and name=='studio_sr_source': continue\n        g.pop(name,None)\n    for other,slot in [('text','studio_model'),('image','studio_pipe'),('video','studio_video_pipe')]:\n        model=g.get(slot)\n        if other==kind or model is None: continue\n        if getattr(model,'_studio_manager',None):\n            for hook in (getattr(model._studio_manager,'model_hooks',None) or []): hook.offload()\n        elif getattr(model,'_all_hooks',None):\n            model.maybe_free_model_hooks()\n        else:\n            model.to('cpu')\n    gc.collect();torch.cuda.empty_cache()\n    g['studio_active_kind']=kind\n";}
    private synchronized void scheduleResult(long gen,String target,String file,long start,long delay){
        if(!active(gen)||recovery.isShutdown())return;
        ScheduledFuture<?> previous=resultPoll;if(previous!=null)previous.cancel(false);
        resultPoll=recovery.schedule(()->recoverResult(gen,target,file,start),delay,TimeUnit.MILLISECONDS);
    }
    private JSONObject resultConnection(String target)throws Exception{
        JSONObject current=pollConnection;
        if(current!=null&&target.equals(pollTarget))return current;
        current=connectionFor(target);pollConnection=current;pollTarget=target;pollConnectionAt=SystemClock.elapsedRealtime();return current;
    }
    private void recoverResult(long gen,String target,String file,long start){
        if(!active(gen))return;
        if(resultAuthNeeded&&authPending){scheduleResult(gen,target,file,start,3000);return;}
        if(SystemClock.elapsedRealtime()-start>TimeUnit.MINUTES.toMillis(videoJob||!specialJob.isEmpty()?60:30)){
            uncertain=true;
            note("結果を確認できませんでした。GPU管理の結果再取得を試してください。生成要求は再送しません。");
            if(finish(gen,"結果未確認 · GPU管理から結果を再取得")){WebSocket ws=socket;if(ws!=null)ws.cancel();}
            return;
        }
        boolean manifestMissing=false;JSONObject checkedConnection=null;
        try{
            JSONObject conn=resultConnection(target);checkedConnection=conn;manifestMissing=true;
            JSONObject stored;try{stored=request(proxy(conn,"/api/contents/"+file+"?type=file&format=text&content=1"),"GET",null);}catch(IOException e){if(!String.valueOf(e.getMessage()).startsWith("HTTP 404"))throw e;stored=request(proxy(conn,"/api/contents/content/"+file+"?type=file&format=text&content=1"),"GET",null);}
            manifestMissing=false;recoveryIdleSince=0;JSONObject result=new JSONObject(stored.getString("content"));
            String kind=result.optString("kind");
            if("text".equals(kind)){
                String value=result.getString("text");
                archiveText(value);if(finish(gen,"実行完了 · GPU稼働中"))deliverText(gen,value);
            }else if("images".equals(kind)){
                JSONArray items=result.getJSONArray("items");ArrayList<JSONObject> batch=new ArrayList<>();
                if(items.length()<1||items.length()>8)throw new IOException("Invalid image count");
                for(int n=0;n<items.length();n++){if(!active(gen))return;JSONObject item=items.getJSONObject(n);state("画像を受信中 "+(n+1)+"/"+items.length());batch.add(getImageItem(gen,conn,item,n));}
                if(finish(gen,result.optBoolean("interrupted")?"生成を中断 · 完成済み画像を保存":"画像生成完了 · GPU稼働中"))showImageBatch(gen,batch);
            }else if("image".equals(kind)){
                byte[] bytes=android.util.Base64.decode(result.getString("png"),android.util.Base64.DEFAULT);
                if(isBlind(activeWork)){if(bytes.length<8||bytes[0]!=(byte)0x89||bytes[1]!=0x50||bytes[2]!=0x4e||bytes[3]!=0x47)throw new IOException("Invalid image data");ArrayList<JSONObject> batch=new ArrayList<>();batch.add(archiveImage(gen,bytes,activeWork.optLong("seed",-1),0,activeWork.optString("sampler"),""));if(finish(gen,"画像生成完了 · GPU稼働中"))showImageBatch(gen,batch);}
                else{Bitmap bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length);if(bmp==null)throw new IOException("Invalid image data");if(finish(gen,"画像生成完了 · GPU稼働中"))deliverImage(gen,bmp);}
            }else if("video".equals(kind)){
                File mp4=recoverVideo(gen,conn,result);archiveVideo(mp4);if(finish(gen,"動画生成完了 · GPU稼働中"))deliverVideo(gen,mp4);
            }else if("storage".equals(kind)){
                String action=result.optString("action");if("mount".equals(action)){driveReadyRuntime=target;if(finish(gen,"Drive接続完了"))ui(()->{renderLibrary();storageMessage("Drive接続済み · モデルを保存できます");});}
                else if("cache".equals(action)){String mid=result.getString("id");long bytes=result.getLong("size");if(!validModel(mid)||bytes<=0)throw new IOException("Invalid cache result");getPreferences(0).edit().putString(driveKey(mid),sizeLabel(bytes)).putBoolean("driveApi.v1."+mid,"api".equals(result.optString("backend"))).apply();if(!"api".equals(result.optString("backend")))driveReadyRuntime=target;if(finish(gen,"モデル保存完了"))ui(()->{renderLibrary();storageMessage("Drive保存済み："+shortModel(mid)+" · "+sizeLabel(bytes));});}else throw new IOException("Unknown storage result");
            }else if("error".equals(kind)){
                if(result.optString("text").contains("Drive API HTTP 401")){driveAccess="";driveAccessAt=0;}if(finish(gen,"生成を中断しました".equals(result.optString("text"))?"生成を中断 · GPU稼働中":"実行失敗 · GPU稼働中")){note(result.optString("text"));if(!specialJob.isEmpty())storageMessage(result.optString("text"));String trace=result.optString("traceback");if(!trace.isEmpty())note(trace);}
            }else throw new IOException("Unknown result format");
            if(gen==generation&&!executing){WebSocket ws=socket;if(ws!=null)ws.close(1000,"result received");}
            return;
        }catch(Exception e){
            String detail=String.valueOf(e.getMessage());boolean notReady=detail.startsWith("HTTP 404");if(!notReady||SystemClock.elapsedRealtime()-pollConnectionAt>15000){pollConnection=null;pollTarget="";}boolean auth=detail.matches("(?s).*(HTTP|PNG HTTP) (401|403).*");
            long now=SystemClock.elapsedRealtime();
            if(notReady&&manifestMissing&&checkedConnection!=null&&(recoveryNotice||fastResultSignal)&&!imageInterruptRequested){
                try{String known=target.equals(kernelRuntime)?kernel:"";if(recoveryKernelsIdle(checkedConnection,known)){
                    if(recoveryIdleSince==0)recoveryIdleSince=now;
                    else if(now-recoveryIdleSince>=10000){note("Pythonは停止済みで結果ファイルがありません。復旧待ちを終了します。保存済みの画像は維持します。");if(finish(gen,"結果なし · 再生成できます")){WebSocket ws=socket;if(ws!=null)ws.cancel();}return;}
                }else recoveryIdleSince=0;}catch(Exception ignored){recoveryIdleSince=0;}
            }else recoveryIdleSince=0;
            if((!notReady||recoveryNotice||fastResultSignal&&now-start>30000)&&(!detail.equals(lastResultError)||now-lastResultErrorAt>30000)){lastResultError=detail;lastResultErrorAt=now;note("結果取得: "+e.getClass().getSimpleName()+" "+detail);}
            if(auth){
                resultAuthNeeded=true;state("結果取得に再認証が必要 · GPUは維持");update();
                if(lastResultAuthAttempt==0||now-lastResultAuthAttempt>120000){lastResultAuthAttempt=now;ui(()->{if(active(gen)&&foreground&&!authPending)authorize();});}
            }else if(fastResultSignal&&active(gen)){state("処理終了 · 結果取得を再試行中");}
            // The result may not exist yet. Never resend a generation request.
        }
        if(active(gen)&&!recovery.isShutdown())scheduleResult(gen,target,file,start,resultAuthNeeded?5000:fastResultSignal?2500:8000);
    }
    private synchronized void execute(String code,boolean persist){
        if(executing||busy||uncertain||runtime.isEmpty()||storageBusy)return;
        specialJob=code.startsWith("# STUDIO_MOUNT")?"mount":code.startsWith("# STUDIO_CACHE")?"cache":"";activeWork=persist&&specialJob.isEmpty()?draftWork:null;final boolean special=!specialJob.isEmpty(),mountJob="mount".equals(specialJob),apiCacheJob=code.startsWith("# STUDIO_CACHE_API");driveAuthInProgress=false;videoJob=persist&&videoMode&&!special;final String requestedModel=persist&&!special?(videoJob?videoModel:model.getText().toString().trim()):"";final String sourceMode=special||code.startsWith("# STUDIO_UPSCALE")?"web":modelSource(requestedModel);final boolean apiRestore=persist&&!special&&"drive".equals(sourceMode)&&apiDriveSaved(requestedModel),mountRestore=persist&&!special&&"drive".equals(sourceMode)&&!apiRestore,needsDriveAccess=apiCacheJob||apiRestore;final String driveCredential=needsDriveAccess&&directDriveReady()?driveAccess:"";final String hfCredential=persist&&!special?hfAccess:"";final boolean needsHfAccess=!hfCredential.isEmpty();if(persist&&!special)note("HF credential: "+(needsHfAccess?"present · sending via password input":"not configured · public models only"));if(needsDriveAccess&&driveCredential.isEmpty()){toast("Driveに再接続してください");showPage("library");armIdle();return;}if(mountRestore&&!runtime.equals(driveReadyRuntime)){toast("旧方式のDrive保存です。通常取得に戻すかDriveへ保存し直してください");showPage("library");armIdle();return;}final String selectedSavedModel=persist&&imageMode&&!videoJob&&!special&&"local".equals(sourceMode)?requestedModel:"";if(persist&&!special)note("Model source: "+sourceMode+" · "+requestedModel);
        idleSince=0;beginTransfer();executing=true;recoveryNotice=false;recoveryIdleSince=0;imageInterruptReady=false;imageInterruptRequested=false;resultAuthNeeded=false;lastResultAuthAttempt=0;lastResultErrorAt=0;lastResultError="";fastResultSignal=false;pollConnection=null;long gen=++generation;String target=runtime;if(special){storageMessage(mountJob?"Drive接続中…":"モデル保存中…");}else if(videoJob){videoView.pause();videoResultInfo.setText("生成中 · 前回の動画は保存可能");}else if(isBlind(activeWork)){clearForBlindGeneration(activeWork.optString("id"));}else if(!imageMode||blindCanvas){output.setText("");image.setImageDrawable(null);image.setVisibility(View.GONE);hasImage=false;saveImage.setVisibility(View.GONE);animateImage.setVisibility(View.GONE);clearImageResults();}state("実行準備中…");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);update();
        saveProject();worker.execute(()->{try{
            JSONObject c=connectionFor(target);
            if(!active(gen))return;
            String localFile=selectedSavedModel.isEmpty()?"":uploadSavedCheckpoint(gen,target,selectedSavedModel,c);
            String actualCode="import base64\nstudio_local_checkpoint="+pythonText(localFile)+"\nstudio_local_size="+(localFile.isEmpty()?0:uploadedSize)+"\nstudio_requested_model="+pythonText(localFile.isEmpty()?requestedModel:"")+"\n"+(apiRestore?driveApiCode(false):mountRestore?driveCacheReadCode():"studio_cached_path=''\n")+code;
            if(!localFile.isEmpty())c=connectionFor(target);
            if(!active(gen))return;
            actualCode=(persist&&!special?dependencyPrelude():"")+performancePrelude()+(persist&&!special?loadingProgressPrelude():"")+"studio_hf_token=False\n"+(needsHfAccess?"import getpass\nstudio_hf_token=getpass.getpass('STUDIO_HF_ACCESS').strip()\nif not studio_hf_token: raise ValueError('Hugging Face authorization missing')\nfrom huggingface_hub import HfApi\ntry:\n    studio_who=HfApi().whoami(token=studio_hf_token)\n    print('HF authentication: verified | account '+str(studio_who.get('name','')),flush=True)\n    del studio_who\nexcept Exception as exc: raise ValueError('Hugging Face token verification failed: '+type(exc).__name__) from None\n":"")+actualCode;
            final JSONObject driveConn=c;pollConnection=c;pollTarget=target;pollConnectionAt=SystemClock.elapsedRealtime();
            if(kernel.isEmpty()||!target.equals(kernelRuntime)){kernel=request(proxy(c,"/api/kernels"),"POST",obj("name","python3","path","")).getString("id");kernelRuntime=target;}
            String id=UUID.randomUUID().toString(), file="studio-result-"+id+".json";
            JSONObject msg=obj("header",obj("msg_id",id,"username","studio","session",session,"msg_type","execute_request","version","5.3"),"parent_header",obj(),"metadata",obj(),"content",obj("code",persist?persistedCode(actualCode,file):actualCode,"silent",false,"store_history",!special,"user_expressions",obj(),"allow_stdin",mountJob||needsDriveAccess||needsHfAccess,"stop_on_error",true),"channel","shell","buffers",new JSONArray());
            if(!active(gen))return;
            socket=wsHttp.newWebSocket(proxy(c,"/api/kernels/"+kernel+"/channels?session_id="+session).build(),new WebSocketListener(){
                private boolean failed=false, resultSeen=false; private boolean outerSyntaxFailure=false;
                private volatile boolean sent=false;
                private long sentAt=0;
                @Override public void onOpen(WebSocket ws,Response res){
                    if(!active(gen)){ws.cancel();return;}
                    state("Python実行中…");sentAt=SystemClock.elapsedRealtime();
                    synchronized(MainActivity.this){if(!active(gen)){ws.cancel();return;}if(persist)markPending(target,file);sent=ws.send(msg.toString());if(sent&&persist&&imageMode&&!videoJob&&!special){imageInterruptReady=true;update();}}
                    if(!sent){finish(gen,"実行要求を送信できませんでした");ws.cancel();return;}
                    if(persist&&!recovery.isShutdown())scheduleResult(gen,target,file,sentAt,fastResultSignal?0:8000);
                }
                @Override public void onMessage(WebSocket ws,String raw){if(!active(gen))return;try{
                    JSONObject m=new JSONObject(raw);String mt=m.optString("msg_type",m.optJSONObject("header")==null?"":m.getJSONObject("header").optString("msg_type"));if(mountJob&&"colab_request".equals(mt)){handleDriveRequest(gen,target,driveConn,ws,m);return;}JSONObject parent=m.optJSONObject("parent_header");if(parent==null||!id.equals(parent.optString("msg_id")))return;
                    String type=m.optString("msg_type",m.optJSONObject("header")==null?"":m.getJSONObject("header").optString("msg_type"));JSONObject content=m.optJSONObject("content");if(content==null)return;
                    if("input_request".equals(type)){if(needsHfAccess&&"STUDIO_HF_ACCESS".equals(content.optString("prompt").trim())){sendSecretInput(ws,m,hfCredential,"STUDIO_HF_ACCESS");return;}if(needsDriveAccess){sendDriveAccess(ws,m,driveCredential);return;}}
                    if("stream".equals(type)){
                        String t=content.optString("text");StringBuilder visibleLog=new StringBuilder();for(String line:t.split("\n")){if(!line.startsWith("STUDIO_LOAD_PROGRESS:")&&!line.startsWith("STUDIO_ERROR_JSON:"))visibleLog.append(line).append("\n");}if(visibleLog.length()>0)note(visibleLog.toString());
                        for(String line:t.split("\n")){if(line.startsWith("STUDIO_LOAD_PROGRESS:")){if(persist)receiveLoadProgress(gen,line);continue;}if(line.startsWith("STUDIO_STAGE:"))state(line.substring(13));if(persist&&line.startsWith("STUDIO_IMAGE_READY:")){try{JSONObject item=new JSONObject(line.substring("STUDIO_IMAGE_READY:".length()).trim());recovery.execute(()->receiveEarlyImage(gen,target,item));}catch(Exception ignored){}}if(persist&&line.startsWith("STUDIO_ERROR_JSON:")){try{JSONObject failure=new JSONObject(line.substring("STUDIO_ERROR_JSON:".length()));if("error".equals(failure.optString("kind"))&&finish(gen,"生成を中断しました".equals(failure.optString("text"))?"生成を中断 · GPU稼働中":"実行失敗 · GPU稼働中")){note(failure.optString("text"));String trace=failure.optString("traceback");if(!trace.isEmpty())note(trace);if(!specialJob.isEmpty())storageMessage(failure.optString("text"));ws.close(1000,"error received");return;}}catch(Exception ignored){}}if(persist&&line.trim().equals("STUDIO_RESULT_READY:"+file)){fastResultSignal=true;scheduleResult(gen,target,file,sentAt,0);}}
                        if(!persist&&!"stderr".equals(content.optString("name")))ui(()->{if(gen==generation)output.append(t);});
                    }
                    if("error".equals(type)){failed=true;if("SyntaxError".equals(content.optString("ename"))&&!fastResultSignal){outerSyntaxFailure=true;}note(content.optString("ename")+": "+content.optString("evalue"));JSONArray trace=content.optJSONArray("traceback");if(trace!=null)for(int n=0;n<trace.length();n++)note(trace.optString(n));}
                    if("display_data".equals(type)||"execute_result".equals(type)){
                        JSONObject data=content.optJSONObject("data");
                        if(data!=null){
                            if(persist&&data.has("application/vnd.colabstudio.image+json")){JSONObject item=data.optJSONObject("application/vnd.colabstudio.image+json");if(item!=null)recovery.execute(()->receiveInlineImage(gen,item));}
                            else if(!persist&&!isBlind(activeWork)&&data.has("image/png")){
                                byte[] bytes=android.util.Base64.decode(data.getString("image/png"),android.util.Base64.DEFAULT);
                                Bitmap bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                                if(bmp!=null){resultSeen=true;deliverImage(gen,bmp);}
                            }else if(data.has("text/plain")){
                                String t=data.optString("text/plain");
                                if(t.startsWith("STUDIO_RESULT_TEXT:")){if(!persist){resultSeen=true;String value=t.substring(19);deliverText(gen,value);}}
                                else if(!persist)ui(()->{if(gen==generation)output.append(t+"\n");});
                                else note(t);
                            }
                        }
                    }
                    if("execute_reply".equals(type)&&"error".equals(content.optString("status"))){failed=true;if("SyntaxError".equals(content.optString("ename"))&&!fastResultSignal)outerSyntaxFailure=true;}
                    if("status".equals(type)&&"idle".equals(content.optString("execution_state"))){
                        if(!persist){finish(gen,failed?"実行失敗 · GPU稼働中":"実行完了 · GPU稼働中");ws.close(1000,"done");}
                        else if(outerSyntaxFailure&&!fastResultSignal){note("Python構文エラーのため生成結果は作成されていません");finish(gen,"実行失敗 · Python構文エラー");ws.close(1000,"syntax error");}else{state(failed?"実行失敗 · エラー詳細を取得中…":"処理終了 · 保存された生成結果を取得中…");fastResultSignal=true;scheduleResult(gen,target,file,sentAt,0);}
                    }
                }catch(Exception e){note("出力解析エラー: "+e.getClass().getSimpleName());}}
                private void disconnected(String reason){
                    if(!active(gen))return;
                    note(reason);
                    if(persist&&sent){state("通信切断 · 結果を確認中（解放せずにお待ちください）");recoveryNotice=true;recoveryIdleSince=0;update();note("生成要求は送信済みです。結果を確認します。必要なら中断できます。");}
                    else{
                        if(sent)uncertain=true;
                        kernel="";finish(gen,sent?"接続エラー · ランタイムを解放してください":"接続エラー · 再試行可能");
                    }
                }
                @Override public void onFailure(WebSocket ws,Throwable e,Response r){disconnected("Jupyter接続切断: "+(r==null?e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage()):r.code()));}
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
        if(executing||busy||authPending||gpuDialog||storageBusy)return;
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!getPreferences(0).getBoolean("generationNotificationAsked.v1",false)){getPreferences(0).edit().putBoolean("generationNotificationAsked.v1",true).apply();notificationGeneratePending=true;notificationGenerateImage=pic;requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},241);return;}
        if(!getPreferences(0).getString(PENDING,"").isEmpty()&&!runtime.isEmpty()){if(token.isEmpty())authorize();else if(!resumePending())toast("前回の生成を確認するかGPUを解放してください");return;}
        if(uncertain){toast("GPUを解放してから再試行してください");showPage("runtime");return;}
        rememberDraft();String m=model.getText().toString().trim(), p=pic?combinedPositivePrompt():prompt.getText().toString();if(pic&&m.toLowerCase(Locale.ROOT).contains("flux.2-klein")&&"mask".equals(imageEditMode)){toast("Kleinはマスクを使わない指示編集に対応しています。元画像を再選択してプロンプトで指示してください");return;}if(pic&&"mask".equals(imageEditMode)){if(imageRegionPrompt.trim().isEmpty()){editRegionPrompt();return;}}if(pic)p=effectiveImagePrompt(p,imageRegionPrompt,"mask".equals(imageEditMode),regionUseBase,qualityTags);
        if(!validModel(m)||(!pic&&m.contains("::"))){toast("モデルIDは owner/model 形式で入力");return;}if(pic&&promptHelperRepo(m)){guidePromptHelper();return;}if(pic&&ggufModel(m)&&!m.contains("::")){startImageGuide(m);return;}if(p.trim().isEmpty()){toast("プロンプトを入力してください");return;}if(pic&&!planApproved(m)){preflightImagePlan(m);return;}
        try{
            int w=Integer.parseInt(width.getText().toString()),h=Integer.parseInt(height.getText().toString()),st=Integer.parseInt(steps.getText().toString()),max=Integer.parseInt(tokens.getText().toString());double guidance=Double.parseDouble(cfg.getText().toString()),temperature=Double.parseDouble(temp.getText().toString());long sd=Long.parseLong(seed.getText().toString());
            if(pic&&(w<256||h<256||w>IMAGE_MAX_EDGE||h>IMAGE_MAX_EDGE||w%8!=0||h%8!=0||st<1||st>100||!Double.isFinite(guidance)||guidance<0||guidance>30||sd< -1))throw new IllegalArgumentException("画像設定: 256〜3072px（8の倍数）、Steps 1〜100、CFG 0〜30、Seed -1以上");
            if(!pic&&(max<1||max>4096||!Double.isFinite(temperature)||temperature<0||temperature>2))throw new IllegalArgumentException("文章設定: Temperature 0〜2、最大トークン 1〜4096");
            String sys=systemPrompt.getText().toString();
            if(!pic&&(!m.equals(chatModel)||!sys.equals(chatSystem))){conversationReset();chatModel=m;chatSystem=sys;}
            JSONArray messages=new JSONArray();if(!sys.isEmpty())messages.put(obj("role","system","content",sys));for(int i=0;i<conversation.length();i++)messages.put(conversation.get(i));messages.put(obj("role","user","content",p));
            pendingPrompt=p;chatPending=!pic;addModel(m,pic);
            final boolean randomImageSeed=pic&&sd<0;java.security.SecureRandom imageSeedRandom=new java.security.SecureRandom();if(randomImageSeed)sd=imageSeedRandom.nextLong()&Long.MAX_VALUE;
            JSONArray promptVariants=new JSONArray();String rawNegative=negative.getText().toString();if(pic){HashSet<Long> usedSeeds=new HashSet<>();for(int i=0;i<imageCount;i++){long actualSeed=i==0?sd:randomImageSeed?imageSeedRandom.nextLong()&Long.MAX_VALUE:(sd+i)&Long.MAX_VALUE;while(randomImageSeed&&usedSeeds.contains(actualSeed))actualSeed=imageSeedRandom.nextLong()&Long.MAX_VALUE;usedSeeds.add(actualSeed);Random dice=promptRandom(actualSeed);String positive=expandDynamicPrompt(p,dice,0),neg=expandDynamicPrompt(rawNegative,dice,0);if(positive.trim().isEmpty())throw new IllegalArgumentException("抽選後のプロンプトが空です");promptVariants.put(obj("seed",actualSeed,"prompt",positive,"negative",neg));}}
            double strength=pic&&!imageSourcePath.isEmpty()?Double.parseDouble(imageStrength.getText().toString()):0.45;
            if(pic&&(!Double.isFinite(strength)||strength<0.05||strength>1||!m.toLowerCase(Locale.ROOT).contains("flux.2-klein")&&!imageSourcePath.isEmpty()&&st*strength<1))throw new IllegalArgumentException("元画像の強さを0.05〜1.0に設定してください（Stepsとの積は1以上）");
            String encodedSource=pic&&!imageSourcePath.isEmpty()?android.util.Base64.encodeToString(readInput(imageSourcePath),android.util.Base64.NO_WRAP):"";String encodedMask=pic&&"mask".equals(imageEditMode)?android.util.Base64.encodeToString(readInput(imageMaskPath),android.util.Base64.NO_WRAP):"";String encodedRef=pic&&!imageRefPath.isEmpty()?android.util.Base64.encodeToString(readInput(imageRefPath),android.util.Base64.NO_WRAP):"";
            draftWork=pic?obj("id",UUID.randomUUID().toString(),"type","image","blind",blindMode,"created",System.currentTimeMillis(),"model",m,"prompt",p,"rawPrompt",prompt.getText().toString(),"promptBlocks",promptBlocksSnapshot(),"tagMode",tagMode,"negative",rawNegative,"rawNegative",rawNegative,"promptVariants",promptVariants,"width",w,"height",h,"steps",st,"cfg",guidance,"seed",sd,"sampler",imageSampler,"count",imageCount,"source",imageSourcePath,"mask",imageMaskPath,"editMode",imageEditMode,"regionPrompt",imageRegionPrompt,"regionUseBase",regionUseBase,"qualityTags",qualityTags,"reference",imageRefPath,"referenceType",imageRefType,"referenceScale",imageRefScale,"loras",new JSONArray(imageLoras.toString()),"components",new JSONObject(imageComponents.toString()),"strength",strength,"parent",parentWork):obj("id",UUID.randomUUID().toString(),"type","text","created",System.currentTimeMillis(),"model",m,"prompt",p,"system",sys,"temperature",temperature,"tokens",max,"messages",messages,"parent",parentWork);
            note("----- "+new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(new Date())+" -----");
            note("Model: "+m+" | "+(pic?"Image "+w+"x"+h+" steps="+st+" cfg="+guidance+" seed="+sd:"Text max_tokens="+max+" temperature="+temperature));
            String head="import torch, gc, base64, json\nfrom IPython.display import display\nassert torch.cuda.is_available(), 'GPU unavailable'\nmodel_id="+pythonText(m)+"\nprompt="+pythonText(p)+"\n";
            String imageCleanup="    globals().pop('studio_pipe',None)\n    globals().pop('pipe',None)\n    globals().pop('args',None)\n    studio_image_key=None\n    gc.collect();torch.cuda.empty_cache()\n";String textCleanup="    globals().pop('studio_model',None)\n    globals().pop('tok',None)\n    globals().pop('inputs',None)\n    globals().pop('result',None)\n    studio_text_key=None\n    gc.collect();torch.cuda.empty_cache()\n";
            String code;
            if(pic){
                code=head+"import io\nloras=json.loads("+pythonText(imageLoras.toString())+")\nref_data="+pythonText(encodedRef)+"\nref_type="+pythonText(imageRefType)+"\nref_scale="+imageRefScale+"\nstudio_component_choices=json.loads("+pythonText(imageComponents.toString())+")\nadapter_key=(json.dumps(loras,sort_keys=True),ref_type if ref_data else '',json.dumps(studio_component_choices,sort_keys=True))\nstudio_park_models('image')\nif globals().get('studio_image_key') != ('image',model_id,studio_local_checkpoint,studio_cached_path,adapter_key) or 'studio_pipe' not in globals():\n"+imageCleanup+"    print('STUDIO_STAGE:モデル情報・互換性を確認中…',flush=True)\n    import inspect\n    from huggingface_hub import list_repo_files, hf_hub_download\n    repo,_,selected_file=model_id.partition('::')\n    studio_source=studio_cached_path or repo\n    files=[] if studio_local_checkpoint else [os.path.relpath(os.path.join(root,n),studio_cached_path) for root,dirs,names in os.walk(studio_cached_path) for n in names] if studio_cached_path else list_repo_files(repo,token=studio_hf_token)\n    if not studio_local_checkpoint and not studio_cached_path:\n        from huggingface_hub import HfApi\n        studio_info=HfApi().model_info(repo,token=studio_hf_token)\n        studio_library=str(getattr(studio_info,'library_name','') or '').lower()\n        studio_tags={str(t).lower() for t in (getattr(studio_info,'tags',None) or [])}\n        studio_has_diffusers=any(x in files for x in ('model_index.json','modular_model_index.json'))\n        if not selected_file and (studio_library in ('mlx','mflux','mlx-lm','mlx-vlm') or studio_tags.intersection({'mlx','mflux','mlx-lm','mlx-vlm'})) and studio_library!='diffusers':\n            raise ValueError('This repository uses Apple MLX/MFLUX weights, not a CUDA Diffusers checkpoint. Select a Diffusers or compatible GGUF variant: '+repo)\n    if not selected_file and not studio_local_checkpoint and not any(x in files for x in ('model_index.json','modular_model_index.json')):\n        ggufs=[x for x in files if x.lower().endswith('.gguf') and not any(t in x.lower() for t in ('vae','clip','text_encoder','qwen3','lora','adapter','tokenizer'))]\n        if len(ggufs)==1: selected_file=ggufs[0]\n        elif ggufs: raise ValueError('Choose a .gguf file in the model library')\n    if selected_file.lower().endswith('.gguf'):\n        import sys, subprocess, importlib.util\n        if importlib.util.find_spec('gguf') is None:\n            print('STUDIO_STAGE:GGUFライブラリを準備中…',flush=True)\n            subprocess.run([sys.executable,'-m','pip','install','-q','gguf'],check=True)\n        if 'diffusers' in sys.modules:\n            from diffusers.utils import import_utils as studio_import_utils\n            check=getattr(studio_import_utils,'is_gguf_available',None)\n            if callable(check) and not check(): raise RuntimeError('GGUF installed but Diffusers cached the previous environment. Use GPU management: Python environment restart (GPU retained), then retry.')\n    import diffusers\n    from diffusers import AutoPipelineForText2Image, StableDiffusionXLPipeline, StableDiffusionPipeline\n    def studio_check_hub_access(repo_id):\n        from huggingface_hub import HfApi\n        from huggingface_hub.errors import GatedRepoError,RepositoryNotFoundError,HfHubHTTPError\n        if not isinstance(repo_id,str) or os.path.isdir(repo_id): return\n        try:\n            hub=HfApi()\n            info=hub.model_info(repo_id,token=studio_hf_token)\n            if info.gated or info.private:\n                if not studio_hf_token: raise ValueError('Hugging Face authorization required: https://huggingface.co/'+repo_id+' . Accept access terms, then configure a Read token in Model Library.')\n                hub.auth_check(repo_id,token=studio_hf_token)\n                print('HF access verified: '+repo_id,flush=True)\n        except GatedRepoError as exc:\n            status=exc.response.status_code if exc.response is not None else 'unknown'\n            raise ValueError('Hugging Face gated model: HTTP '+str(status)+' | token '+('present' if studio_hf_token else 'missing')+' | https://huggingface.co/'+repo_id+' . Accept model terms and grant token read access.') from None\n        except RepositoryNotFoundError as exc:\n            status=exc.response.status_code if exc.response is not None else 'unknown'\n            raise ValueError('Hugging Face repository inaccessible: HTTP '+str(status)+' | token '+('present' if studio_hf_token else 'missing')+' | https://huggingface.co/'+repo_id) from None\n        except HfHubHTTPError as exc:\n            if exc.response is not None and exc.response.status_code in (401,403): raise ValueError('Hugging Face access denied: https://huggingface.co/'+repo_id+' . Check token and model access.') from None\n            raise\n    def studio_read_index(source,available):\n        for filename in ('modular_model_index.json','model_index.json'):\n            if filename in available:\n                path=os.path.join(source,filename) if os.path.isdir(source) else hf_hub_download(repo_id=source,filename=filename,token=studio_hf_token)\n                with open(path,encoding='utf-8') as f: index=json.load(f)\n                return index,filename.startswith('modular_') or 'ModularPipeline' in str(index.get('_class_name',''))\n        raise ValueError('No Diffusers pipeline configuration in '+source+'. This may be a component-only or ComfyUI repository. Set Model composition > Base to a full Diffusers repository, not the checkpoint repository.')\n    def studio_resolve_base_options(candidates,manual,weight_name):\n        import re\n        from huggingface_hub import HfApi\n        api=HfApi()\n        valid=lambda x:isinstance(x,str) and re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+',x) and '..' not in x\n        options=list(dict.fromkeys(x for x in candidates if valid(x) or isinstance(x,str) and os.path.isdir(x)))\n        # Known multi-variant repack: repository-level ancestry alone cannot distinguish Raw and Turbo.\n        # Use the selected denoiser filename, never a default variant.\n        if repo.lower()=='comfy-org/krea-2':\n            stem=os.path.basename(weight_name).lower()\n            if 'turbo' in stem: official='krea/Krea-2-Turbo'\n            elif 'raw' in stem: official='krea/Krea-2-Raw'\n            else: official=None\n            if official:\n                if manual and manual.lower().startswith('krea/krea-2-') and manual.lower()!=official.lower(): raise ValueError('Base variant conflicts with selected denoiser: '+manual+' vs '+official)\n                if not manual or manual.lower()==repo.lower():\n                    print('Resolved ComfyUI variant: '+official,flush=True)\n                    return [official]\n        if isinstance(manual,str) and manual.lower()=='black-forest-labs/flux-3-image-klein-pup':\n            if 'flux' in (repo+' '+weight_name).lower() and 'klein' in (repo+' '+weight_name).lower():\n                correct='black-forest-labs/flux-3-image-klein'+('-base' if 'base' in (repo+' '+weight_name).lower() else '')\n                print('PUP is a prompt helper, not a base pipeline; using '+correct,flush=True)\n                return [correct]\n            raise ValueError('PUP is a prompt upsampler, not an image pipeline. Open Model composition and choose a full image model.')\n        if manual and manual.lower()!=repo.lower(): return [manual]\n        if manual: print('Selected base equals checkpoint repository; looking for its pipeline or declared upstream',flush=True)\n        pending=list(dict.fromkeys(([manual] if manual else [])+options))\n        seen=set();usable=[];errors=[]\n        for depth in range(3):\n            follow=[]\n            for candidate in pending[:12]:\n                if candidate.lower() in seen: continue\n                seen.add(candidate.lower())\n                try:\n                    available=files if candidate==studio_source or candidate==repo else list_repo_files(candidate,token=studio_hf_token)\n                    if any(n in available for n in ('model_index.json','modular_model_index.json')):\n                        usable.append(candidate)\n                        continue\n                    if os.path.isdir(candidate): continue\n                    info=api.model_info(candidate,token=studio_hf_token)\n                    card=info.card_data.to_dict() if info.card_data else {}\n                    refs=card.get('base_model') or []\n                    if isinstance(refs,str): refs=[refs]\n                    if not isinstance(refs,(list,tuple)): refs=[]\n                    refs=list(refs)+[t.split(':',2)[-1] for t in (info.tags or []) if isinstance(t,str) and t.startswith('base_model:')]\n                    follow.extend(x for x in refs if valid(x) and x.lower() not in seen)\n                except Exception as exc:\n                    errors.append(candidate+' ('+type(exc).__name__+')')\n            if usable: break\n            pending=list(dict.fromkeys(follow))\n            if not pending: break\n        if not usable and errors: raise ValueError('Could not inspect base pipeline metadata: '+str(errors)+'. Check Hugging Face access or select an explicit Diffusers base.')\n        return list(dict.fromkeys(usable))\n    def studio_pipeline_class(index,modular):\n        name=index.get('_class_name','')\n        cls=getattr(diffusers,name,None) if isinstance(name,str) else None\n        parent=getattr(diffusers,'ModularPipeline' if modular else 'DiffusionPipeline',None)\n        if parent is None or not isinstance(cls,type) or not issubclass(cls,parent) or not cls.__module__.startswith('diffusers.'):\n            raise ValueError('Pipeline '+str(name)+' is not available as a built-in Diffusers class (version '+diffusers.__version__+'). Update Diffusers; custom code is not executed.')\n        if loras and (modular or not all(callable(getattr(cls,n,None)) for n in ('load_lora_weights','set_adapters','get_list_adapters'))):\n            raise ValueError('このモデルの実行方式はLoRAに非対応です: '+str(name)+'。追加モデルを外すか、LoRA対応の標準Diffusers版を選んでください。')\n        return cls\n    def studio_component_overrides(source,index,modular,dtype,pipeline=None):\n        choices={k:v for k,v in studio_component_choices.items() if k!='base'}\n        if not choices: return {}\n        import transformers\n        result={}\n        for slot,value in choices.items():\n            if slot not in ('text_encoder','text_encoder_2','text_encoder_3','vae'): raise ValueError('Invalid component slot: '+slot)\n            if modular:\n                try: spec=pipeline.get_component_spec(slot)\n                except KeyError: raise ValueError('This pipeline does not have component '+slot) from None\n                component_cls=spec.type_hint\n                ref_repo=spec.pretrained_model_name_or_path or source\n                ref_sub=spec.subfolder or ''\n            else:\n                spec=index.get(slot)\n                if not isinstance(spec,(list,tuple)) or len(spec)<2 or spec[0] not in ('transformers','diffusers') or not spec[1]: raise ValueError('This pipeline does not have component '+slot)\n                component_cls=getattr(transformers if spec[0]=='transformers' else diffusers,spec[1],None)\n                ref_repo=source\n                ref_sub=slot\n            if not isinstance(component_cls,type) or not component_cls.__module__.startswith(('transformers.','diffusers.')) or not callable(getattr(component_cls,'from_pretrained',None)): raise ValueError('Unsupported built-in component class: '+str(component_cls))\n            repo_id,_,location=value.partition('::')\n            studio_check_hub_access(repo_id)\n            gguf_file=location.lower().endswith('.gguf')\n            subfolder='' if gguf_file else location\n            is_text=slot.startswith('text_encoder')\n            if gguf_file and not is_text: raise ValueError('GGUF override only supported for compatible Transformers text encoders')\n            print('STUDIO_STAGE:追加部品の設定確認 · '+slot,flush=True)\n            opts=dict(token=studio_hf_token)\n            if is_text:\n                config_class=getattr(component_cls,'config_class',None)\n                if config_class is None: raise ValueError('Encoder config class unavailable')\n                ref_config=config_class.from_pretrained(ref_repo,subfolder=ref_sub,**opts)\n                if gguf_file:\n                    # The base config supplies the exact encoder architecture; the GGUF loader validates its weights.\n                    candidate_config=ref_config\n                    try:\n                        from transformers import AutoConfig\n                        actual=AutoConfig.from_pretrained(repo_id,gguf_file=location,trust_remote_code=False,**opts)\n                        candidate_config=actual\n                    except (ValueError,OSError,NotImplementedError) as exc:\n                        raise ValueError('Cannot identify GGUF encoder architecture: '+str(exc)) from None\n                else:\n                    candidate_config=config_class.from_pretrained(repo_id,subfolder=subfolder,**opts)\n                def studio_text_signature(c):\n                    d=c.to_dict()\n                    t=d.get('text_config') or d\n                    v=d.get('vision_config') or {}\n                    return (d.get('model_type'),tuple(t.get(k) for k in ('model_type','hidden_size','d_model','vocab_size','num_hidden_layers','num_layers','num_attention_heads','num_key_value_heads','intermediate_size')),tuple(v.get(k) for k in ('model_type','hidden_size','depth','out_hidden_size')))\n                if studio_text_signature(ref_config)!=studio_text_signature(candidate_config): raise ValueError('Encoder configuration mismatch for '+slot+'; use the same architecture and vocabulary as '+ref_repo+'/'+ref_sub)\n                print('STUDIO_STAGE:テキストエンコーダーを読み込み中 · '+slot,flush=True)\n                load_args=dict(torch_dtype=dtype,config=candidate_config,trust_remote_code=False,output_loading_info=True,token=studio_hf_token)\n                if gguf_file: load_args['gguf_file']=location\n                else: load_args.update(subfolder=subfolder,use_safetensors=True)\n                loaded=component_cls.from_pretrained(repo_id,**load_args)\n                if not isinstance(loaded,tuple) or len(loaded)!=2: raise ValueError('Encoder loader cannot verify loaded weights')\n                model,info=loaded\n                if info.get('missing_keys') or info.get('mismatched_keys') or info.get('error_msgs'): raise ValueError('Incomplete encoder weights: '+str(info.get('missing_keys',[])[:5]))\n                if info.get('unexpected_keys'): print('Encoder extra weights: '+str(info['unexpected_keys'][:5]),flush=True)\n            else:\n                ref_config=component_cls.load_config(ref_repo,subfolder=ref_sub,**opts)\n                candidate_config=component_cls.load_config(repo_id,subfolder=subfolder,**opts)\n                keys=('latent_channels','in_channels','out_channels','block_out_channels','down_block_types','up_block_types','scaling_factor','shift_factor','latents_mean','latents_std','patch_size')\n                def comparable(v): return json.dumps(v,sort_keys=True,default=str)\n                if any(comparable(ref_config.get(k))!=comparable(candidate_config.get(k)) for k in keys): raise ValueError('VAE structure or latent normalization mismatch')\n                print('STUDIO_STAGE:VAEを読み込み中…',flush=True)\n                model,info=component_cls.from_pretrained(repo_id,subfolder=subfolder,torch_dtype=torch.float32,use_safetensors=True,output_loading_info=True,**opts)\n                if any(info.get(k) for k in ('missing_keys','mismatched_keys','error_msgs')): raise ValueError('Incomplete VAE weights: '+str(info.get('missing_keys',[])[:5]))\n            if any(p.is_meta for p in model.parameters()): raise ValueError('Component has uninitialized weights: '+slot)\n            result[slot]=model\n            print('Component override loaded: '+slot+' | '+value+' | '+type(model).__name__,flush=True)\n        return result\n    def studio_load_pipeline(source,index,modular,dtype,replacement=None,component='transformer'):\n        cls=studio_pipeline_class(index,modular)\n        print('Pipeline config: '+cls.__name__+' | '+('modular' if modular else 'standard')+' | dtype '+str(dtype),flush=True)\n        if modular:\n            from diffusers import ModularPipeline,ComponentsManager\n            manager=ComponentsManager()\n            print('STUDIO_STAGE:パイプライン構成を取得中…',flush=True)\n            p=ModularPipeline.from_pretrained(source,components_manager=manager,trust_remote_code=False,token=studio_hf_token)\n            if 'prompt' not in {x.name for x in p.blocks.inputs} or 'images' not in {x.name for x in p.blocks.outputs}: raise ValueError('The modular workflow does not expose prompt and images')\n            overrides=studio_component_overrides(source,index,True,dtype,p)\n            if replacement is not None: overrides[component]=replacement\n            if overrides: p.update_components(**overrides)\n            names=list(dict.fromkeys(x.name for x in p.blocks.expected_components if getattr(x,'default_creation_method','from_pretrained')=='from_pretrained' and x.name not in overrides))\n            print('STUDIO_STAGE:依存モデルのアクセス権を確認中…',flush=True)\n            checked=set()\n            for name in names:\n                spec=p.get_component_spec(name)\n                dep=getattr(spec,'pretrained_model_name_or_path',None)\n                if dep and dep not in checked:\n                    studio_check_hub_access(dep)\n                    checked.add(dep)\n            for name in names:\n                print('STUDIO_STAGE:コンポーネント読み込み · '+name,flush=True)\n                p.load_components(names=[name],dtype=torch.float32 if name=='vae' else dtype,token=studio_hf_token)\n                if getattr(p,name,None) is None: raise ValueError('Required component could not be loaded: '+name+' . Check model format and access permissions.')\n            print('STUDIO_STAGE:コンポーネント配置・CPUオフロード設定中…',flush=True)\n            manager.enable_auto_cpu_offload(device='cuda')\n            p._studio_manager=manager\n            return p\n        kwargs=dict(torch_dtype=dtype,use_safetensors=True,token=studio_hf_token,trust_remote_code=False)\n        kwargs.update(studio_component_overrides(source,index,False,dtype))\n        if replacement is not None: kwargs[component]=replacement\n        print('STUDIO_STAGE:モデル重みを取得・読み込み中…',flush=True)\n        try:\n            p=AutoPipelineForText2Image.from_pretrained(source,**kwargs)\n        except (ValueError,KeyError) as exc:\n            if not any(x in str(exc).lower() for x in ('pipeline','mapping','linked','auto')): raise\n            p=cls.from_pretrained(source,**kwargs)\n        if 'prompt' not in inspect.signature(p.__call__).parameters: raise ValueError('The pipeline does not support text prompts: '+type(p).__name__)\n        vram=torch.cuda.get_device_properties(0).total_memory\n        footprint=sum(sum(t.numel()*t.element_size() for t in m.parameters()) for m in p.components.values() if isinstance(m,torch.nn.Module))\n        if replacement is not None or any(k!='base' for k in studio_component_choices) or footprint>vram*0.65:\n            if not callable(getattr(p,'enable_model_cpu_offload',None)): raise ValueError('Pipeline does not support CPU offload')\n            print('STUDIO_STAGE:CPUオフロードでモデルを配置中…',flush=True)\n            p.enable_model_cpu_offload()\n        else:\n            print('STUDIO_STAGE:モデルをGPUへ配置中…',flush=True)\n            p.to('cuda')\n        return p\n    if selected_file.lower().endswith('.gguf'):\n        if studio_local_checkpoint or studio_cached_path: raise ValueError('GGUF currently supports Hugging Face downloads only')\n        if selected_file not in files: raise ValueError('Selected GGUF file does not exist')\n        from huggingface_hub import HfApi\n        from diffusers import GGUFQuantizationConfig\n        import re\n        api=HfApi()\n        meta=api.model_info(repo,token=studio_hf_token)\n        card=meta.card_data.to_dict() if meta.card_data else {}\n        bases=card.get('base_model') or []\n        if isinstance(bases,str): bases=[bases]\n        if not isinstance(bases,(list,tuple,set)): bases=[]\n        tags=[t.split(':',2)[-1] for t in (getattr(meta,'tags',None) or []) if isinstance(t,str) and t.startswith('base_model:')]\n        def studio_valid_repo(x): return isinstance(x,str) and re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+',x) and '..' not in x\n        declared=list(dict.fromkeys(x.strip() for x in list(bases)+tags if isinstance(x,str) and studio_valid_repo(x.strip())))\n        # Legacy GGUFs without metadata: use only a narrow, known naming fallback.\n        if not declared:\n            key=re.sub(r'[^a-z0-9]+','',(repo+' '+selected_file).lower())\n            match=re.search(r'flux2klein(base)?(4b|9b)(base)?',key)\n            if match: declared=['black-forest-labs/FLUX.2-klein-'+('base-' if match.group(1) or match.group(3) else '')+match.group(2).upper()]\n            elif 'flux1schnell' in key: declared=['black-forest-labs/FLUX.1-schnell']\n            elif 'flux1dev' in key: declared=['black-forest-labs/FLUX.1-dev']\n            elif 'zimageturbo' in key: declared=['Tongyi-MAI/Z-Image-Turbo']\n            elif 'qwenimage' in key: declared=['Qwen/Qwen-Image']\n        declared=studio_resolve_base_options(declared,studio_component_choices.get('base'),selected_file)\n        declared=list({x.lower():x for x in declared}.values())\n        if len(declared)!=1: raise ValueError('GGUF needs one unambiguous base_model in model metadata: '+str(declared))\n        base=declared[0]\n        if base.lower()==repo.lower(): raise ValueError('GGUF base_model points to itself')\n        base_meta=api.model_info(base,token=studio_hf_token)\n        if base_meta.gated or base_meta.private:\n            studio_check_hub_access(base)\n        base_files=list_repo_files(base,token=studio_hf_token)\n        index,modular=studio_read_index(base,base_files)\n        studio_pipeline_class(index,modular)\n        candidates=[]\n        for component in ('transformer','unet'):\n            spec=index.get(component)\n            if isinstance(spec,(list,tuple)) and len(spec)>=2 and spec[0]=='diffusers' and isinstance(spec[1],str):\n                cls=getattr(diffusers,spec[1],None)\n                if isinstance(cls,type) and issubclass(cls,diffusers.ModelMixin) and cls.__module__.startswith('diffusers.') and callable(getattr(cls,'from_single_file',None)): candidates.append((component,cls))\n        if len(candidates)!=1: raise ValueError('Cannot identify a unique compatible GGUF denoiser from '+base+' configuration')\n        component,transformer_cls=candidates[0]\n        dtype=torch.bfloat16 if torch.cuda.get_device_capability(0)[0]>=8 else torch.float16\n        print('GGUF repository: '+repo+' | file: '+selected_file+' | base: '+base+' | component: '+transformer_cls.__name__,flush=True)\n        print('STUDIO_STAGE:GGUFモデルを取得中…',flush=True)\n        checkpoint=hf_hub_download(repo_id=repo,filename=selected_file,token=studio_hf_token)\n        import gguf\n        reader=gguf.GGUFReader(checkpoint)\n        raw_names=[t.name for t in reader.tensors]\n        if 'token_embd.weight' in raw_names and any(n.startswith('blk.') and '.attn_q.weight' in n for n in raw_names):\n            del reader\n            raise ValueError('選んだGGUFは言語モデル・Text Encoderの重みです。画像生成本体には使えません。モデルライブラリの構成確認から対応する本体と組み合わせてください。')\n        print('GGUF tensors: '+str(len(raw_names))+' | sample: '+str(raw_names[:6])+' | Diffusers '+diffusers.__version__,flush=True)\n        del reader\n        load_kwargs=dict(config=base,subfolder=component,quantization_config=GGUFQuantizationConfig(compute_dtype=dtype),torch_dtype=dtype,token=studio_hf_token)\n        def studio_gguf_load():\n            import inspect\n            from accelerate import init_empty_weights\n            from diffusers.loaders.single_file_utils import load_single_file_checkpoint\n            from diffusers.loaders.single_file_model import SINGLE_FILE_LOADABLE_CLASSES\n            config=transformer_cls.load_config(base,subfolder=component,token=studio_hf_token)\n            with init_empty_weights(): expected_model=transformer_cls.from_config(config)\n            expected={n:tuple(t.shape) for n,t in expected_model.state_dict().items()}\n            required=set(n for n,_ in expected_model.named_parameters())\n            linear_weights={n+'.weight' if n else 'weight' for n,m in expected_model.named_modules() if isinstance(m,torch.nn.Linear)}\n            del expected_model\n            mapper=SINGLE_FILE_LOADABLE_CLASSES.get(transformer_cls.__name__,{}).get('checkpoint_mapping_fn')\n            raw=load_single_file_checkpoint(checkpoint)\n            prefixes=['','model.diffusion_model.','diffusion_model.','model.transformer.','transformer.','module.','model.','_orig_mod.','module.model.diffusion_model.']\n            best=None\n            attempts=[]\n            def studio_shape(t):\n                shape=getattr(t,'quant_shape',None)\n                if shape is not None: return tuple(shape)\n                if getattr(t,'quant_type',None) is not None:\n                    from diffusers.quantizers.gguf.utils import GGML_QUANT_SIZES\n                    block,size=GGML_QUANT_SIZES[t.quant_type]\n                    if t.shape[-1]%size: raise ValueError('Invalid packed GGUF shape')\n                    return (*t.shape[:-1],t.shape[-1]//size*block)\n                return tuple(t.shape)\n            def studio_check(candidate):\n                missing=required-set(candidate)\n                extra=set(candidate)-set(expected)\n                wrong=[]\n                for n,t in candidate.items():\n                    if n not in expected: continue\n                    shape=studio_shape(t)\n                    if shape is not None and shape!=expected[n]: wrong.append(n)\n                return missing,extra,wrong\n            for prefix in prefixes:\n                if prefix and not all(k.startswith(prefix) for k in raw): continue\n                candidate={k[len(prefix):]:v for k,v in raw.items()}\n                for mode in ('native','mapped'):\n                    try:\n                        if mode=='mapped':\n                            if mapper is None: continue\n                            params=inspect.signature(mapper).parameters\n                            kwargs={'config':config} if 'config' in params or any(p.kind==inspect.Parameter.VAR_KEYWORD for p in params.values()) else {}\n                            normalized=mapper(checkpoint=dict(candidate),**kwargs)\n                        else: normalized=candidate\n                        missing,extra,wrong=studio_check(normalized)\n                        score=len(missing)+len(extra)+len(wrong)\n                        if best is None or score<best[0]: best=(score,mode,prefix,sorted(missing)[:8],sorted(extra)[:8],sorted(wrong)[:8])\n                        print('GGUF layout '+mode+' '+repr(prefix)+': missing '+str(len(missing))+' | extra '+str(len(extra))+' | shape '+str(len(wrong)),flush=True)\n                        if score: continue\n                        print('STUDIO_STAGE:検証済みGGUF重みを読み込み中…',flush=True)\n                        # Feed the validated converted dictionary, not the original names.\n                        # Diffusers validates packed GGUF shapes during quantized loading.\n                        from diffusers.quantizers.gguf.utils import dequantize_gguf_tensor\n                        safe_weights=dict(normalized)\n                        restored_count=0\n                        for n,t in normalized.items():\n                            if getattr(t,'quant_type',None) is not None and n not in linear_weights:\n                                decoded=dequantize_gguf_tensor(t).to(dtype)\n                                if tuple(decoded.shape)!=expected[n] or not torch.isfinite(decoded).all(): raise ValueError('Invalid decoded non-linear GGUF weight: '+n)\n                                safe_weights[n]=decoded\n                                restored_count+=1\n                        print('GGUF non-linear weights decoded: '+str(restored_count),flush=True)\n                        loaded=transformer_cls.from_single_file(safe_weights,**load_kwargs)\n                        for n,p in list(loaded.named_parameters()):\n                            if n not in linear_weights and getattr(p,'quant_type',None) is not None:\n                                raise ValueError('Packed GGUF weight remained outside a linear layer: '+n)\n                            if n in expected and studio_shape(p)!=expected[n]: raise ValueError('Loaded GGUF shape mismatch: '+n)\n                        leftover=[n for n,p in loaded.named_parameters() if p.is_meta]\n                        if leftover:\n                            del loaded\n                            raise RuntimeError('GGUF contains uninitialized parameters: '+str(leftover[:8]))\n                        return loaded\n                    except Exception as exc:\n                        attempts.append(mode+' '+repr(prefix)+': '+type(exc).__name__+': '+str(exc)[:350])\n                        print('GGUF layout attempt: '+attempts[-1],flush=True)\n                        gc.collect()\n            raise RuntimeError('GGUF互換性エラー: '+repo+'::'+selected_file+' | Base: '+base+' | Class: '+transformer_cls.__name__+' | Diffusers: '+diffusers.__version__+' | 最良の一致 (mode,prefix,missing,extra,shape): '+str(best[1:] if best else 'none')+' | ローダー詳細: '+str(attempts[-3:])+' | 元モデルと同じ構成のDiffusers対応GGUF、または元の完全なDiffusersモデルを選択してください。欠けた重みは補いません。')\n        print('STUDIO_STAGE:GGUF重みを変換・読み込み中…',flush=True)\n        transformer=studio_gguf_load()\n        print('STUDIO_STAGE:GGUFの追加コンポーネントを準備中…',flush=True)\n        studio_pipe=studio_load_pipeline(base,index,modular,dtype,transformer,component)\n        del transformer\n    elif any(x in files for x in ('model_index.json','modular_model_index.json')) and not selected_file and not studio_local_checkpoint:\n        if studio_component_choices.get('base'): raise ValueError('Manual base configuration is for a single checkpoint or GGUF. Clear Base for a full pipeline.')\n        if not studio_cached_path: studio_check_hub_access(repo)\n        index,modular=studio_read_index(studio_source,files)\n        dtype=torch.bfloat16 if torch.cuda.get_device_capability(0)[0]>=8 and (modular or 'transformer' in index) else torch.float16\n        studio_pipe=studio_load_pipeline(studio_source,index,modular,dtype)\n    else:\n        candidates=[x for x in files if x.lower().endswith('.safetensors') and ('/' not in x or x.lower().startswith(('diffusion_models/','unet/'))) and not any(t in x.lower() for t in ('lora','adapter','refiner','vae','text_encoder','clip','-of-'))]\n        if studio_local_checkpoint:\n            pass\n        elif selected_file:\n            if selected_file not in files or not selected_file.endswith('.safetensors'):\n                raise ValueError('Selected checkpoint does not exist')\n        elif len(candidates)==1:\n            selected_file=candidates[0]\n        else:\n            raise ValueError('Choose a full safetensors checkpoint in the model library (LoRA is not a full model).')\n        if studio_local_checkpoint:\n            import os\n            checkpoint=studio_local_checkpoint if os.path.exists(studio_local_checkpoint) else os.path.join('/content',studio_local_checkpoint)\n            if os.path.getsize(checkpoint)!=studio_local_size: raise IOError('Uploaded checkpoint size mismatch')\n        else:\n            print('STUDIO_STAGE:チェックポイントをダウンロード中…',flush=True)\n            checkpoint=os.path.join(studio_cached_path,selected_file) if studio_cached_path else hf_hub_download(repo_id=repo,filename=selected_file,token=studio_hf_token)\n        print('STUDIO_STAGE:Safetensors構造を確認中…',flush=True)\n        from safetensors import safe_open\n        with safe_open(checkpoint,framework='pt',device='cpu') as ck:\n            keys=list(ck.keys())\n            is_sd=any(k.startswith('model.diffusion_model.') for k in keys)\n            is_sdxl=is_sd and any(k.startswith('conditioner.embedders.1.') for k in keys)\n            is_sd1=is_sd and any(k.startswith('cond_stage_model.transformer.text_model.') for k in keys)\n            is_sd2=is_sd and any(k.startswith('cond_stage_model.model.') for k in keys)\n        print('Single-file checkpoint: '+os.path.basename(checkpoint)+' | tensors '+str(len(keys))+' | sample '+str(keys[:6]),flush=True)\n        print('STUDIO_STAGE:チェックポイント形式を確認中…',flush=True)\n        if is_sdxl or is_sd1 or is_sd2:\n            loader=StableDiffusionXLPipeline if is_sdxl else StableDiffusionPipeline\n            cfg_repo='stabilityai/stable-diffusion-xl-base-1.0' if is_sdxl else 'stable-diffusion-v1-5/stable-diffusion-v1-5' if is_sd1 else None\n            kwargs=dict(torch_dtype=torch.float16,token=studio_hf_token)\n            if studio_component_choices.get('base'): cfg_repo=studio_component_choices['base']\n            if cfg_repo: kwargs['config']=cfg_repo\n            if any(k!='base' for k in studio_component_choices):\n                if not cfg_repo: raise ValueError('Set a compatible base pipeline to replace SD2 components')\n                studio_check_hub_access(cfg_repo)\n                sd_index,sd_modular=studio_read_index(cfg_repo,list_repo_files(cfg_repo,token=studio_hf_token))\n                if sd_modular: raise ValueError('A full SD checkpoint needs a standard SD pipeline configuration')\n                kwargs.update(studio_component_overrides(cfg_repo,sd_index,False,torch.float16))\n            studio_pipe=loader.from_single_file(checkpoint,**kwargs)\n            if any(k!='base' for k in studio_component_choices): studio_pipe.enable_model_cpu_offload()\n            else: studio_pipe.to('cuda')\n        else:\n            import re\n            from huggingface_hub import HfApi\n            from accelerate import init_empty_weights\n            from diffusers.loaders.single_file_model import SINGLE_FILE_LOADABLE_CLASSES\n            from safetensors.torch import load_file\n            base_candidates=[]\n            if not studio_local_checkpoint and any(x in files for x in ('model_index.json','modular_model_index.json')): base_candidates.append(studio_source)\n            if not studio_local_checkpoint:\n                meta=HfApi().model_info(repo,token=studio_hf_token)\n                card=meta.card_data.to_dict() if meta.card_data else {}\n                declared=card.get('base_model') or []\n                if isinstance(declared,str): declared=[declared]\n                if not isinstance(declared,(list,tuple)): declared=[]\n                declared=list(declared)+[t.split(':',2)[-1] for t in (meta.tags or []) if isinstance(t,str) and t.startswith('base_model:')]\n                base_candidates.extend(x for x in declared if isinstance(x,str) and re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+',x) and '..' not in x and x!=repo)\n            base_candidates=list(dict.fromkeys(base_candidates))\n            if not base_candidates and not studio_local_checkpoint:\n                from diffusers.loaders.single_file_utils import fetch_diffusers_config\n                try:\n                    inferred=fetch_diffusers_config(dict.fromkeys(keys))\n                    inferred_repo=inferred.get('pretrained_model_name_or_path')\n                    if isinstance(inferred_repo,str) and re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+',inferred_repo): base_candidates.append(inferred_repo)\n                except Exception: pass\n            base_candidates=studio_resolve_base_options(base_candidates,studio_component_choices.get('base'),selected_file or os.path.basename(checkpoint))\n            if not base_candidates: raise ValueError('Single-file checkpoint has no identifiable pipeline configuration. Select its Diffusers repository or a checkpoint with base_model metadata. Tensors: '+str(keys[:6]))\n            if len(base_candidates)>1 and base_candidates[0]!=studio_source: raise ValueError('Multiple possible base pipelines: '+str(base_candidates)+'. Select a checkpoint with a unique base model.')\n            base=base_candidates[0]\n            if not os.path.isdir(base): studio_check_hub_access(base)\n            base_files=files if base==studio_source else list_repo_files(base,token=studio_hf_token)\n            index,modular=studio_read_index(base,base_files)\n            studio_pipeline_class(index,modular)\n            candidates=[]\n            for component in ('transformer','unet'):\n                spec=index.get(component)\n                if isinstance(spec,(list,tuple)) and len(spec)>=2 and spec[0]=='diffusers' and isinstance(spec[1],str):\n                    cls=getattr(diffusers,spec[1],None)\n                    if isinstance(cls,type) and issubclass(cls,diffusers.ModelMixin) and callable(getattr(cls,'from_single_file',None)): candidates.append((component,cls))\n            if len(candidates)!=1: raise ValueError('Cannot identify a unique denoiser in base configuration: '+base)\n            component,component_cls=candidates[0]\n            config=component_cls.load_config(base,subfolder=component,token=studio_hf_token)\n            with init_empty_weights(): expected_model=component_cls.from_config(config)\n            expected={n:tuple(t.shape) for n,t in expected_model.state_dict().items()}\n            required={n for n,_ in expected_model.named_parameters()}\n            del expected_model\n            raw=load_file(checkpoint,device='cpu')\n            dtype=torch.bfloat16 if torch.cuda.get_device_capability(0)[0]>=8 else torch.float16\n            quant_keys=[k for k in raw if k.endswith('.comfy_quant')]\n            if quant_keys:\n                print('STUDIO_STAGE:ComfyUI量子化形式を検証中…',flush=True)\n                plans=[]\n                for key in quant_keys:\n                    prefix=key[:-len('comfy_quant')]\n                    meta_tensor=raw[key]\n                    if meta_tensor.dtype!=torch.uint8 or meta_tensor.ndim!=1 or meta_tensor.numel()>8192: raise ValueError('Invalid comfy_quant metadata: '+key)\n                    desc=json.loads(bytes(meta_tensor.tolist()).decode('utf-8'))\n                    fmt=desc.get('format')\n                    if fmt not in ('float8_e4m3fn','float8_e5m2','int8_tensorwise'): raise ValueError('Unsupported ComfyUI quantization format: '+str(fmt)+'; scalar FP8 and scalar/rowwise INT8 are supported')\n                    if set(desc)-{'format','full_precision_matrix_mult'}: raise ValueError('Unsupported ComfyUI quantization options: '+key)\n                    weight=raw.get(prefix+'weight');scale=raw.get(prefix+'weight_scale')\n                    if weight is None or scale is None or not scale.is_floating_point() or not torch.isfinite(scale).all() or not (scale>0).all(): raise ValueError('Invalid quantization scale: '+prefix)\n                    is_int8=fmt=='int8_tensorwise'\n                    if is_int8:\n                        if weight.dtype!=torch.int8 or weight.ndim!=2 or not (scale.numel()==1 or tuple(scale.shape)==(weight.shape[0],1)): raise ValueError('Unsupported INT8 scale/storage layout: '+prefix+' | '+str(tuple(scale.shape))+'; grouped/rotated INT8 requires a different loader')\n                        storage_dtype=torch.int8\n                    else:\n                        if scale.numel()!=1: raise ValueError('Invalid scalar FP8 scale: '+prefix)\n                        storage_dtype=getattr(torch,fmt,None)\n                        if storage_dtype is None: raise ValueError('PyTorch does not support '+fmt)\n                        if weight.dtype not in (storage_dtype,torch.uint8): raise ValueError('FP8 storage dtype mismatch: '+prefix)\n                    if prefix+'input_scale' in raw:\n                        if is_int8: raise ValueError('Unexpected activation scale for int8_tensorwise: '+prefix)\n                        act=raw[prefix+'input_scale']\n                        if act.numel()!=1 or not act.is_floating_point() or not torch.isfinite(act).all() or act.item()<=0: raise ValueError('Invalid activation scale: '+prefix)\n                    plans.append((key,prefix,storage_dtype))\n                try:\n                    import psutil\n                    extra_bytes=sum(raw[p+'weight'].numel() for _,p,_ in plans)\n                    largest=max(raw[p+'weight'].numel() for _,p,_ in plans)*6\n                    if psutil.virtual_memory().available<extra_bytes+largest+2*1024**3: raise ValueError('Quantized weight restoration needs more CPU RAM. Choose High RAM or a native quantized Diffusers model.')\n                except ImportError: pass\n                for n,(key,prefix,storage_dtype) in enumerate(plans):\n                    weight=raw[prefix+'weight']\n                    if weight.dtype==torch.uint8: weight=weight.view(storage_dtype)\n                    scale=raw[prefix+'weight_scale'].float()\n                    if scale.numel()==1: scale=scale.reshape(())\n                    restored=(weight.float()*scale).to(dtype)\n                    if not torch.isfinite(restored).all(): raise ValueError('Quantized weight restoration overflow: '+prefix)\n                    raw[prefix+'weight']=restored\n                    for suffix in ('comfy_quant','weight_scale','input_scale'): raw.pop(prefix+suffix,None)\n                    if n==0 or (n+1)%32==0 or n+1==len(plans): print('STUDIO_STAGE:量子化された重みを復元中 '+str(n+1)+'/'+str(len(plans)),flush=True)\n                del weight,restored,plans\n                print('ComfyUI FP8/INT8 restored to '+str(dtype)+'; original quantized runtime speed/memory benefits are not retained',flush=True)\n            mapper=SINGLE_FILE_LOADABLE_CLASSES.get(component_cls.__name__,{}).get('checkpoint_mapping_fn')\n            prefixes=['','model.diffusion_model.','diffusion_model.','model.transformer.','transformer.','module.','model.','_orig_mod.']\n            chosen=None;best=None\n            for prefix in prefixes:\n                if prefix and not all(k.startswith(prefix) for k in raw): continue\n                candidate={k[len(prefix):]:v for k,v in raw.items()}\n                try:\n                    converted=candidate if required.issubset(candidate) else mapper(checkpoint=dict(candidate),config=config) if mapper is not None else candidate\n                    missing=required-set(converted);extra=set(converted)-set(expected)\n                    wrong=[n for n,t in converted.items() if n in expected and tuple(t.shape)!=expected[n]]\n                    if best is None or len(missing)+len(extra)+len(wrong)<sum(len(v) for v in best): best=(missing,extra,wrong)\n                    print('Checkpoint layout '+repr(prefix)+': missing '+str(len(missing))+' extra '+str(len(extra))+' shape mismatch '+str(len(wrong)),flush=True)\n                    if not missing and not extra and not wrong: chosen=candidate;break\n                except Exception as exc: print('Checkpoint layout probe: '+type(exc).__name__,flush=True)\n            if chosen is None: raise ValueError('Checkpoint is not a complete compatible denoiser for '+component_cls.__name__+'; missing/extra/shape mismatch samples: '+str([sorted(x)[:5] for x in best] if best else keys[:6])+'. Use a complete Diffusers pipeline or compatible checkpoint; no random weights substituted.')\n            if any(str(t.dtype).startswith('torch.float8') for t in chosen.values()): raise ValueError('FP8 single-file weights require their declared quantization backend. Select a native Diffusers quantized repository or GGUF.')\n            dtype=torch.bfloat16 if torch.cuda.get_device_capability(0)[0]>=8 else torch.float16\n            print('STUDIO_STAGE:追加コンポーネントを構成中…',flush=True)\n            denoiser=component_cls.from_single_file(chosen,config=base,subfolder=component,torch_dtype=dtype,token=studio_hf_token)\n            if any(p.is_meta for p in denoiser.parameters()): raise ValueError('Single-file loading left uninitialized weights')\n            del raw,chosen,candidate,converted\n            gc.collect()\n            studio_pipe=studio_load_pipeline(base,index,modular,dtype,denoiser,component)\n            del denoiser\n    modular_pipe=hasattr(studio_pipe,'blocks') and hasattr(studio_pipe,'load_components')\n    native_ref=modular_pipe or type(studio_pipe).__name__=='Flux2KleinPipeline'\n    if modular_pipe and loras: raise ValueError('LoRA is not yet implemented for modular workflows')\n    if loras or (ref_data and not native_ref):\n        sd_compatible=type(studio_pipe).__name__ in ('StableDiffusionPipeline','StableDiffusionXLPipeline')\n        flux_reference=type(studio_pipe).__name__=='FluxPipeline' and bool(getattr(studio_pipe.transformer.config,'guidance_embeds',False))\n        if loras and not all(callable(getattr(studio_pipe,n,None)) for n in ('load_lora_weights','set_adapters','get_list_adapters')): raise ValueError('LoRA is not supported by '+type(studio_pipe).__name__+' in this Diffusers version')\n        sd35_reference=type(studio_pipe).__name__=='StableDiffusion3Pipeline' and getattr(studio_pipe.transformer.config,'num_layers',0)==38\n        if ref_data and not native_ref and not (sd_compatible or flux_reference or sd35_reference): raise ValueError('Reference supported on SD1.5, SDXL, compatible FLUX.1-dev and SD3.5 Large pipelines')\n        xl=type(studio_pipe).__name__=='StableDiffusionXLPipeline'\n        if ref_data and not native_ref and type(studio_pipe).__name__=='StableDiffusionPipeline' and studio_pipe.unet.config.cross_attention_dim!=768: raise ValueError('SD2.x reference adapter is not supported')\n        if loras:\n            try: import peft\n            except ImportError: raise RuntimeError('LoRA requires PEFT in the Colab environment') from None\n            print('STUDIO_STAGE:追加モデルを読み込み中…',flush=True)\n            names=[]\n            for i,adapter in enumerate(loras):\n                name='studio_lora_'+str(i)\n                try:\n                    studio_pipe.load_lora_weights(adapter['repo'],weight_name=adapter['file'],adapter_name=name,use_safetensors=True,token=studio_hf_token)\n                    registered=studio_pipe.get_list_adapters()\n                    targets=[component for component,adapters in registered.items() if name in adapters]\n                    if not targets: raise ValueError('No adapter layers were registered')\n                    print('LoRA loaded: '+adapter['repo']+'::'+adapter['file']+' | '+str(targets),flush=True)\n                    names.append(name)\n                except Exception as exc:\n                    raise ValueError('LoRA読み込み失敗: '+adapter['repo']+'::'+adapter['file']+' | '+type(studio_pipe).__name__+' | '+type(exc).__name__+': '+str(exc)) from exc\n            studio_pipe.set_adapters(names,adapter_weights=[float(a['weight']) for a in loras])\n            print('LoRA active: '+str(names),flush=True)\n        if ref_data and not native_ref and flux_reference:\n            if ref_type=='face': raise ValueError('FLUX reference supports general appearance only; choose style reference')\n            print('STUDIO_STAGE:FLUX用の参照モデルを読み込み中…',flush=True)\n            offload=torch.cuda.get_device_properties(0).total_memory/1024**3<48\n            if offload:\n                studio_pipe.remove_all_hooks()\n                studio_pipe.to('cpu')\n                torch.cuda.empty_cache()\n            studio_pipe.load_ip_adapter('XLabs-AI/flux-ip-adapter',weight_name='ip_adapter.safetensors',image_encoder_pretrained_model_name_or_path='openai/clip-vit-large-patch14',token=studio_hf_token)\n            if offload: studio_pipe.enable_model_cpu_offload()\n            else: studio_pipe.to('cuda')\n        elif ref_data and not native_ref and sd35_reference:\n            if ref_type=='face': raise ValueError('SD3.5 reference supports general appearance only; choose style reference')\n            if torch.cuda.get_device_properties(0).total_memory<32*1024**3: raise ValueError('SD3.5 reference requires at least 32GB VRAM in this implementation')\n            print('STUDIO_STAGE:SD3.5用の参照モデルを読み込み中…',flush=True)\n            from transformers import SiglipVisionModel,SiglipImageProcessor\n            enc_id='google/siglip-so400m-patch14-384'\n            studio_pipe.register_modules(image_encoder=SiglipVisionModel.from_pretrained(enc_id,torch_dtype=studio_pipe.transformer.dtype,use_safetensors=True,token=studio_hf_token).to('cuda'),feature_extractor=SiglipImageProcessor.from_pretrained(enc_id,token=studio_hf_token))\n            studio_pipe.load_ip_adapter('InstantX/SD3.5-Large-IP-Adapter',token=studio_hf_token)\n            studio_pipe.to('cuda')\n        elif ref_data and not native_ref:\n            print('STUDIO_STAGE:参照画像用モデルを読み込み中…',flush=True)\n            from transformers import CLIPVisionModelWithProjection\n            encoder=CLIPVisionModelWithProjection.from_pretrained('h94/IP-Adapter',subfolder='models/image_encoder',torch_dtype=torch.float16,use_safetensors=True,token=studio_hf_token).to('cuda')\n            studio_pipe.register_modules(image_encoder=encoder)\n            weight=('ip-adapter-plus-face_sdxl_vit-h.safetensors' if ref_type=='face' else 'ip-adapter-plus_sdxl_vit-h.safetensors') if xl else ('ip-adapter-plus-face_sd15.safetensors' if ref_type=='face' else 'ip-adapter-plus_sd15.safetensors')\n            studio_pipe.load_ip_adapter('h94/IP-Adapter',subfolder='sdxl_models' if xl else 'models',weight_name=weight,image_encoder_folder=None,token=studio_hf_token)\n    studio_image_key=('image',model_id,studio_local_checkpoint,studio_cached_path,adapter_key)\n    studio_default_scheduler=type(studio_pipe.scheduler) if getattr(studio_pipe,'scheduler',None) is not None else None\n    studio_default_config=dict(studio_pipe.scheduler.config) if studio_default_scheduler else {}\n    print('モデル読み込み: %.1f秒'%(time.monotonic()-studio_load_start),flush=True)\nelse:\n    if not getattr(studio_pipe,'_all_hooks',None) and not getattr(studio_pipe,'_studio_manager',None): studio_pipe.to('cuda')\n    print('STUDIO_STAGE:読み込み済み画像モデルを再利用',flush=True)\nstudio_loading_progress=False\nimport inspect, uuid, os\nfrom PIL import Image, ImageOps\nimport diffusers\nsampler="+pythonText(imageSampler)+"\nsource="+pythonText(encodedSource)+"\nmask_data="+pythonText(encodedMask)+"\nstrength="+strength+"\ncount="+imageCount+"\nbase_seed="+sd+"\nrandom_seed_mode="+(randomImageSeed?"True":"False")+"\nstudio_variants=json.loads("+pythonText(promptVariants.toString())+")\nargs=dict(width="+w+",height="+h+",num_inference_steps="+st+",guidance_scale="+guidance+")\nsd_family=type(studio_pipe).__name__ in ('StableDiffusionPipeline','StableDiffusionXLPipeline')\nif sampler!='Default' and not sd_family: raise ValueError('Selected sampler is only supported on SD/SDXL; choose Default')\nmodular_pipe=hasattr(studio_pipe,'blocks') and hasattr(studio_pipe,'load_components')\nklein_family=type(studio_pipe).__name__=='Flux2KleinPipeline'\nnative_ref=klein_family or modular_pipe\nif klein_family and mask_data: raise ValueError('FLUX.2 Klein: use instruction-based image editing without a mask')\nif not sd_family and not native_ref and source: raise ValueError('Image to Image is currently supported on SD/SDXL and FLUX.2 Klein')\nif sampler=='Default':\n    if not modular_pipe and studio_default_scheduler: studio_pipe.scheduler=studio_default_scheduler.from_config(studio_default_config)\nelse:\n    cls={'Euler':diffusers.EulerDiscreteScheduler,'Euler a':diffusers.EulerAncestralDiscreteScheduler,'DPM++ 2M Karras':diffusers.DPMSolverMultistepScheduler,'DDIM':diffusers.DDIMScheduler}[sampler]\n    kwargs={'algorithm_type':'dpmsolver++','solver_order':2,'use_karras_sigmas':True} if sampler=='DPM++ 2M Karras' else {}\n    studio_pipe.scheduler=cls.from_config(studio_default_config,**kwargs)\nif ref_data and not native_ref: studio_pipe.set_ip_adapter_scale(ref_scale)\npipe=studio_pipe\nif native_ref and (source or ref_data):\n    if ref_data and ref_type=='face': raise ValueError('FLUX.2 Klein uses general image references, not a face adapter')\n    refs=[Image.open(io.BytesIO(base64.b64decode(data))).convert('RGB') for data in (source,ref_data) if data]\n    args['image']=refs if len(refs)>1 else refs[0]\n    if modular_pipe:\n        input_names={p.name for p in pipe.blocks.inputs}\n        if 'image' not in input_names: raise ValueError('This modular pipeline does not accept reference images')\n        if 'strength' in input_names: args['strength']=strength\n        if mask_data:\n            if 'mask_image' not in input_names: raise ValueError('This modular pipeline does not support masks')\n            args['image']=ImageOps.fit(refs[0],(args['width'],args['height']))\n            args['mask_image']=ImageOps.fit(Image.open(io.BytesIO(base64.b64decode(mask_data))).convert('L'),args['image'].size)\n    else: print('Instruction-based editing; strength sliders do not apply',flush=True)\nelif source:\n    pipe=(diffusers.AutoPipelineForInpainting if mask_data else diffusers.AutoPipelineForImage2Image).from_pipe(studio_pipe)\n    args['image']=ImageOps.fit(Image.open(io.BytesIO(base64.b64decode(source))).convert('RGB'),("+w+","+h+"))\n    args['strength']=strength\n    if mask_data: args['mask_image']=ImageOps.fit(Image.open(io.BytesIO(base64.b64decode(mask_data))).convert('L'),args['image'].size)\nparams={p.name:p for p in pipe.blocks.inputs} if modular_pipe else inspect.signature(pipe.__call__).parameters\ndef studio_prompt_args(prompt,negative):\n    args={}\n    if negative and 'negative_prompt' in params: args['negative_prompt']=negative\n    elif negative: print('Negative prompt is not supported by this model',flush=True)\n    import re\n    weighted=bool(re.search(r'\\([^()]+:[0-9.]+\\)',prompt+' '+negative))\n    if weighted:\n        if not sd_family: raise ValueError('Weighted tags currently support SD1.5 / SDXL')\n        from importlib.util import find_spec\n        if find_spec('compel') is None:\n            import subprocess,sys,transformers\n            ver='2.5.1' if int(transformers.__version__.split('.')[0])>=5 else '2.3.1'\n            print('STUDIO_STAGE:タグ強調用ライブラリを準備中…',flush=True)\n            subprocess.run([sys.executable,'-m','pip','install','--disable-pip-version-check','--no-deps','compel=='+ver],check=True)\n        from compel import CompelForSD,CompelForSDXL\n        def convert_weighted(s): return re.sub(r'\\(([^()]+):([0-9.]+)\\)',lambda m:'('+m.group(1)+')'+m.group(2),s)\n        with torch.inference_mode():\n            encoder=CompelForSDXL(studio_pipe) if type(studio_pipe).__name__=='StableDiffusionXLPipeline' else CompelForSD(studio_pipe)\n            conditioning=encoder(convert_weighted(prompt),negative_prompt=convert_weighted(negative))\n            args['prompt_embeds']=conditioning.embeds\n            args['negative_prompt_embeds']=conditioning.negative_embeds\n            if type(studio_pipe).__name__=='StableDiffusionXLPipeline':\n                args['pooled_prompt_embeds']=conditioning.pooled_embeds\n                args['negative_pooled_prompt_embeds']=conditioning.negative_pooled_embeds\n            args.pop('negative_prompt',None)\n        del encoder,conditioning\n        prompt=None\n    if ref_data and not native_ref and type(studio_pipe).__name__=='FluxPipeline' and 'true_cfg_scale' in params and negative: args['true_cfg_scale']=4.0\n    if 'prompt_embeds' not in args:\n        if 'prompt' not in params: raise ValueError('This pipeline does not accept a text prompt: '+type(pipe).__name__)\n        if not isinstance(prompt,str) or not prompt.strip(): raise ValueError('Image prompt is empty before pipeline invocation')\n        args['prompt']=prompt\n    elif 'prompt_embeds' not in params: raise ValueError('This pipeline does not accept prompt embeddings')\n    return {k:v for k,v in args.items() if k in params}\nif ref_data and not native_ref:\n    if 'ip_adapter_image' not in params: raise ValueError('Reference image is not supported by this editing pipeline')\n    args['ip_adapter_image']=Image.open(io.BytesIO(base64.b64decode(ref_data))).convert('RGB')\nif 'generator' not in params: raise ValueError('This pipeline does not expose reproducible seeds')\nignored=sorted(set(args)-set(params))\nif ignored: print('Unsupported inputs omitted: '+str(ignored),flush=True)\nargs={k:v for k,v in args.items() if k in params}\nif modular_pipe:\n    args['output']='images'\n    if 'guidance_scale' not in params and getattr(pipe,'guider',None) is not None and callable(getattr(pipe.guider,'new',None)):\n        try: pipe.update_components(guider=pipe.guider.new(guidance_scale="+guidance+"))\n        except (TypeError,ValueError): print('Using pipeline default guidance',flush=True)\nprint('Image pipeline: '+type(pipe).__name__+' | reference image: '+str('image' in args),flush=True)\ndef studio_image_progress(pipeline,step,timestep,values):\n    studio_step[0]=step+1\n    print('STUDIO_STAGE:画像 '+str(studio_i+1)+'/'+str(count)+' · step '+str(step+1)+'/'+str("+st+"),flush=True)\n    return values\nif 'callback_on_step_end' in params: args['callback_on_step_end']=studio_image_progress\nitems=[]\nimport secrets,random,hashlib\nstudio_seen_pixels=set()\nstudio_base_args=args.copy()\nfor studio_i in range(count):\n    variant=studio_variants[studio_i]\n    actual_seed=int(variant['seed'])\n    args=studio_base_args.copy()\n    random.seed(actual_seed)\n    torch.manual_seed(actual_seed)\n    try:\n        import numpy as np\n        np.random.seed(actual_seed%(1<<32))\n    except ImportError: pass\n    args.update(studio_prompt_args(variant['prompt'],variant['negative']))\n    studio_generator=torch.Generator(device='cpu').manual_seed(actual_seed)\n    args['generator']=studio_generator\n    studio_seed_state=studio_generator.get_state().clone()\n    print('Image seed: '+str(actual_seed)+' | '+('random' if random_seed_mode else 'fixed sequence')+' | explicit CPU generator + global RNG',flush=True)\n    print('STUDIO_STAGE:GPUで画像を生成中 '+str(studio_i+1)+'/'+str(count),flush=True)\n    studio_infer_start=time.monotonic()\n    import threading,subprocess\n    studio_step=[0]\n    studio_monitor_stop=threading.Event()\n    def studio_monitor(stop,step,started):\n        while not stop.is_set():\n            try:\n                stats=subprocess.check_output(['nvidia-smi','--query-gpu=utilization.gpu,memory.used,memory.total','--format=csv,noheader,nounits'],text=True,timeout=5).strip().splitlines()[0].split(',')\n                gpu,used,total=[x.strip() for x in stats]\n                print('GPU monitor: '+str(int(time.monotonic()-started))+'s | step '+str(step[0])+' | GPU '+gpu+'% | VRAM '+used+'/'+total+' MiB',flush=True)\n            except Exception as exc: print('GPU monitor unavailable: '+type(exc).__name__,flush=True)\n            if stop.wait(30): break\n    monitor=threading.Thread(target=studio_monitor,args=(studio_monitor_stop,studio_step,studio_infer_start),daemon=True)\n    monitor.start()\n    try:\n        with torch.inference_mode():\n            result_images=pipe(**args)\n            img=(result_images if modular_pipe else result_images.images)[0]\n        del result_images\n        if torch.equal(studio_seed_state,studio_generator.get_state()): print('Seed diagnostic: pipeline did not advance the supplied CPU generator; it may use another RNG path.',flush=True)\n    finally:\n        studio_monitor_stop.set()\n        monitor.join(timeout=6)\n    print('画像推論: %.1f秒'%(time.monotonic()-studio_infer_start),flush=True)\n    if mask_data: img=Image.composite(img.convert('RGB'),args['image'].convert('RGB'),args['mask_image'])\n    pixel_hash=hashlib.sha256(img.tobytes()).hexdigest()\n    print('Image pixel SHA256: '+pixel_hash[:16],flush=True)\n    if pixel_hash in studio_seen_pixels: print('Seed diagnostic: exact duplicate image despite different seed; pipeline may ignore noise or reuse conditioning.',flush=True)\n    studio_seen_pixels.add(pixel_hash)\n    filename='studio-image-'+str(uuid.uuid4())+'.png'\n    img.save(filename,format='PNG',compress_level=1)\n    items.append({'file':filename,'size':os.path.getsize(filename),'seed':actual_seed,'sampler':type(getattr(pipe,'scheduler',None)).__name__,'revision':os.path.basename(studio_cached_path) if studio_cached_path else ''})\n    print('STUDIO_IMAGE_READY:'+json.dumps(dict(items[-1],index=studio_i)),flush=True)\n    del img\n    args.clear()\nstudio_result={'kind':'images','items':items}\nargs.clear();studio_base_args.clear()\n";
            }else{
                code=head+"studio_park_models('text')\nif globals().get('studio_text_key') != ('text',model_id,studio_cached_path) or 'studio_model' not in globals():\n"+textCleanup+"    print('STUDIO_STAGE:文章モデルを取得・読み込み中…',flush=True)\n    from transformers import AutoTokenizer, AutoConfig, AutoModelForCausalLM, AutoModelForSeq2SeqLM\n    tok=AutoTokenizer.from_pretrained(studio_cached_path or model_id,trust_remote_code=False,token=studio_hf_token)\n    studio_config=AutoConfig.from_pretrained(studio_cached_path or model_id,trust_remote_code=False,token=studio_hf_token)\n    loader=AutoModelForSeq2SeqLM if studio_config.is_encoder_decoder else AutoModelForCausalLM\n    studio_model=loader.from_pretrained(studio_cached_path or model_id,torch_dtype=torch.float16,use_safetensors=True,trust_remote_code=False,token=studio_hf_token).to('cuda')\n    studio_text_key=('text',model_id,studio_cached_path)\n    print('モデル読み込み: %.1f秒'%(time.monotonic()-studio_load_start),flush=True)\nelse:\n    studio_model.to('cuda')\n    print('読み込み済み文章モデルを再利用',flush=True)\nmessages=json.loads("+pythonText(messages.toString())+")\ntry:\n    formatted=tok.apply_chat_template(messages,tokenize=False,add_generation_prompt=True)\nexcept (ValueError, TypeError):\n    formatted='\\n'.join(x['role']+': '+x['content'] for x in messages)+'\\nassistant:'\ninputs=tok(formatted,return_tensors='pt').to('cuda')\nprint('STUDIO_STAGE:GPUで文章を生成中…',flush=True)\nargs=dict(max_new_tokens="+max+",do_sample="+(temperature>0?"True":"False")+")\nif args['do_sample']: args['temperature']="+temperature+"\nstudio_infer_start=time.monotonic()\nwith torch.inference_mode():\n    result=studio_model.generate(**inputs,**args)\nprint('文章推論: %.1f秒'%(time.monotonic()-studio_infer_start),flush=True)\ngenerated=tok.decode(result[0] if studio_model.config.is_encoder_decoder else result[0,inputs['input_ids'].shape[1]:],skip_special_tokens=True)\nstudio_result={'kind':'text','text':generated}\ndisplay({'text/plain':'STUDIO_RESULT_TEXT:'+generated},raw=True)\n";
            }
            if(pic&&isBlind(draftWork))clearForBlindGeneration(draftWork.optString("id"));
            launchGeneration(code);
        }catch(Exception e){stopTransfer();chatPending=false;toast(e.getMessage()==null?"設定値を確認してください":e.getMessage());}
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("storageId",pendingStorageId);out.putString("storageUrl",pendingStorageUrl);out.putString("storageName",pendingStorageName);}
    @Override protected void onStart(){super.onStart();foreground=true;if(!token.isEmpty()){loadBalance(false);if(!executing&&!busy)resumePending();}}
    @Override protected void onStop(){foreground=false;super.onStop();if(model!=null&&!videoMode)rememberDraft();if(videoView!=null&&videoView.isPlaying())videoView.pause();clock.removeCallbacks(persistLog);saveLog();}
    @Override public void onBackPressed(){if(executing||transferRequested){moveTaskToBack(true);return;}super.onBackPressed();}
    @Override protected void onDestroy(){gpuRetryCancelled=true;Call download=storageCall;if(download!=null)download.cancel();stopTransfer();clock.removeCallbacksAndMessages(null);clock.removeCallbacks(persistLog);saveLog();generation++;executing=false;super.onDestroy();if(socket!=null)socket.cancel();clock.removeCallbacks(timer);balanceWorker.shutdownNow();catalog.shutdownNow();exportWorker.shutdown();previewWorker.shutdownNow();tagWorker.shutdownNow();if(jaTranslator!=null)jaTranslator.close();recovery.shutdownNow();worker.shutdown();token="";}
}
