package ua.obdgps.nav

import android.Manifest
import android.app.Activity
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.speech.tts.TextToSpeech
import android.speech.RecognizerIntent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Circle
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Polyline
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.model.RectangularBounds
import com.google.android.libraries.places.api.net.SearchByTextRequest
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * The ONLY mobile navigation map. Google SDK renders tiles, Routes API provides
 * alternative driving routes. A separate route odometer draws the estimated
 * in-app marker; nothing is sent to Android mock location providers.
 */
class GoogleDrMapActivity:Activity() {
    private val handler=Handler(Looper.getMainLooper())
    private var mapLinkReady=false
    override fun onNewIntent(newIntent:Intent){
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        if(mapLinkReady)consumeMapLink()
    }
    private fun consumeMapLink(){
        val query=intent.getStringExtra("shared_map_destination")?.take(1000)?:return
        intent.removeExtra("shared_map_destination")
        if(query.isBlank())return
        val open={
            pickingOrigin=false
            pickingDestination=false
            searchField.setText(query)
            search(forceAddress=true)
        }
        if(active)AlertDialog.Builder(this).setTitle("Новая точка назначения")
            .setMessage("Заменить текущий маршрут новой целью?")
            .setPositiveButton("Открыть"){_,_->open()}
            .setNegativeButton("Отмена",null).show()
        else open()
    }
    private val client by lazy { GoogleRouteClient(applicationContext) }
    private val session by lazy { PhoneRouteSession(applicationContext) }
    // Only a routing origin: never overrides the actual GPS or vehicle position.
    private val originPrefs by lazy {getSharedPreferences("fyt_route_origin",MODE_PRIVATE)}
    private val buildings3dPrefs by lazy {
        getSharedPreferences("fyt_map_3d_buildings",MODE_PRIVATE)
    }
    private val fytCapabilities by lazy { FytHeadUnitProfile.read(this) }
    private val widescreen:Boolean get() =
        BuildConfig.FYT7870_HEAD_UNIT &&
            resources.configuration.orientation==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
    /** Keeps search/route card clear of FYT's right-side speed controls
     * across the various 1024x600, 1280x720 and high-density panels. */
    private fun fytPanelWidth():Int=dp(
        (resources.configuration.screenWidthDp-120).coerceIn(300,560))
    private fun fytGuidanceWidth():Int=dp(
        GuidanceCameraAnchor.panelWidth(resources.configuration.screenWidthDp))
    private var fytTopPanel:LinearLayout?=null
    private var fytLeftColumn:LinearLayout?=null
    private var fytSpeedBadge:LinearLayout?=null
    private var fytRightControls:LinearLayout?=null
    private val fytRoutePreview:Boolean get()=widescreen && !active &&
        candidates.isNotEmpty() && !pickingOrigin && !pickingDestination
    private var paddedMode:Int?=null
    private var drivingPadding:GuidanceCameraAnchor.Padding?=null
    private fun updateMapPadding(){
        val google=map?:return
        val mode=when {
            widescreen && active -> 2
            placesShowing && widescreen -> 3
            fytRoutePreview -> 1
            else -> 0
        }
        if(mode==2){
            if(!::mapView.isInitialized || mapView.width<2 || mapView.height<2)return
            val padding=GuidanceCameraAnchor.drivingPadding(
                mapView.width,mapView.height,fytGuidanceWidth()+dp(24),dp(12),dp(42))
            if(paddedMode==mode && drivingPadding==padding)return
            drivingPadding=padding
            paddedMode=mode
            google.setPadding(padding.left,padding.top,padding.right,padding.bottom)
            return
        }
        if(paddedMode==mode)return
        drivingPadding=null
        paddedMode=mode
        when(mode){
            // Reserve the left panels and the existing right-side controls.
            // Fit route geometry inside the remaining right-hand map viewport.
            1 -> google.setPadding(fytGuidanceWidth()+dp(24),dp(12),dp(108),dp(16))
            3 -> google.setPadding(fytPanelWidth()+dp(30),dp(12),dp(72),dp(16))
            else -> google.setPadding(0,dp(if(widescreen)86 else 155),0,dp(if(widescreen)176 else 229))
        }
    }
    private val searchPrefs by lazy { SearchPlacesPrefs(applicationContext) }
    private val startupProbe by lazy { StartupPositionProbe(this) { onApproximateStartupFix(it) } }
    private var restoredSnapshot:PhoneRouteSession.Snapshot?=null
    private var savedRouteRefreshAttempted=false
    private val geocodeWorker=Executors.newSingleThreadExecutor()
    private lateinit var mapView:MapView
    private lateinit var searchField:EditText
    private lateinit var searchBar:LinearLayout
    private var searchPopup:PopupWindow?=null
    private val placesClient by lazy {
        require(BuildConfig.GOOGLE_PLACES_KEY.isNotBlank()){"Ключ Places не настроен"}
        if(!Places.isInitialized())Places.initializeWithNewPlacesApiEnabled(
            applicationContext,BuildConfig.GOOGLE_PLACES_KEY,Locale("uk","UA"))
        Places.createClient(applicationContext)
    }
    private val placesQuota by lazy { PlacesSearchQuota(applicationContext) }
    private lateinit var placePanel:LinearLayout
    private lateinit var placeRows:LinearLayout
    private lateinit var placeTitle:TextView
    private lateinit var placeRepeat:Button
    private val placeMarkers=mutableListOf<Marker>()
    private val placesShowing:Boolean get()=::placePanel.isInitialized &&
        placePanel.visibility==View.VISIBLE
    private var placeQuery=""
    private var placeLoading=false
    private var placeMapMoved=false
    private data class PlaceHit(val name:String,val address:String,val point:LatLng)
    private val voiceSearchRequestCode=8106
    private lateinit var tripRow:LinearLayout
    private lateinit var bottomPanel:LinearLayout
    private lateinit var regularActions:LinearLayout
    private var fytGuidanceRow:LinearLayout?=null
    private var fytNoticeBanner:LinearLayout?=null
    private var fytNoticeStatus:TextView?=null
    private var fytNoticeDirection:TextView?=null
    private var fytNoticeHardware:TextView?=null
    private lateinit var status:TextView
    private lateinit var direction:TextView
    private lateinit var hardwareStatus:TextView
    private lateinit var routeOptions:LinearLayout
    private lateinit var routesRow:HorizontalScrollView
    private lateinit var originButton:Button
    private lateinit var destinationButton:Button
    private lateinit var routeButton:Button
    private lateinit var startButton:Button
    private lateinit var stopButton:Button
    private lateinit var maneuverCard:LinearLayout
    private lateinit var maneuverTitle:TextView
    private lateinit var maneuverDistance:TextView
    private lateinit var maneuverGlyph:TextView
    private lateinit var etaValue:TextView
    private lateinit var remainingValue:TextView
    private lateinit var speedValue:TextView
    private lateinit var speedBadgeBackground:GradientDrawable
    private lateinit var speedNumber:TextView
    private lateinit var speedSourceLabel:TextView
    private var displayedSpeedSource="НЕТ ДАННЫХ"
    private var map:GoogleMap?=null
    private var destination:RoutingEngine.Point?=null
    private var manualOrigin:RoutingEngine.Point?=null
    private var pickingOrigin=false
    private var pickingDestination=false
    private var originMarker:Marker?=null
    private var routeRequestId=0
    private var candidates=emptyList<RoutingEngine.Route>()
    private var chosen=0
    private var polylines=ArrayList<Polyline>()
    private var car:Marker?=null
    // Animates only the displayed Google Maps marker, never the sensor/DR pose.
    private var carAnimator:ValueAnimator?=null
    // Independent animation clock: GPS produces ~1 Hz samples, but marker
    // and camera must continue moving between them at display frame rate.
    private var motionTarget:LatLng?=null
    private var motionTargetBearing=0f
    private var motionTargetMs=0L
    private var motionTargetGyroYaw=0.0
    private var motionSpeedKmh=0.0
    private var motionForecastAllowed=false
    private var motionFrameMs=0L
    private var motionCameraMs=0L
    private val fytArrowTurn=SmoothCameraMath.BearingFollower()
    private val fytCameraTurn=SmoothCameraMath.BearingFollower()
    private var motionRoute:RoutingEngine.Route?=null
    private var motionRouteLengths=DoubleArray(0)
    private var motionRouteBends=emptyList<RouteTurnMatcher.Bend>()
    private var motionTargetAlong:Double?=null
    private var motionVisualAlong:Double?=null
    private var cameraDesired:CameraPosition?=null
    private var remainingRoute:RoutingEngine.Route?=null
    private var remainingAlongMeters=0.0
    private var accuracyCircle:Circle?=null
    private var initialPositionCentered=false
    private var initialPositionAccuracy=Float.POSITIVE_INFINITY
    private var cameraHeading:Double?=null
    private val departureHeading=DepartureHeading()
    private val gpsCameraStability=GpsCameraStability()
    private val gpsDisplaySmoother=GpsDisplaySmoother()
    private var guidanceGpsTrusted=false
    private var cameraZoom:Float?=null
    private var speech:TextToSpeech?=null
    private var speechReady=false
    private var voiceEnabled=false
    private lateinit var soundButton:Button
    private lateinit var buildings3dButton:Button
    // 3D building geometry is independently switchable from the camera pitch.
    private var buildings3dEnabled=true
    private var inspectingBuildings3d=false
    private var announcedKey=""
    private var arrivalSinceMs=0L
    private var offRouteSinceMs=0L
    private var lastRerouteAt=0L
    private var reroutePending=false
    private val trafficPrefs by lazy { NavigatorPrefs(applicationContext) }
    private val routeBudget by lazy { RouteRequestBudget(applicationContext) }
    private var quotaSnapshot:RouteQuotaSnapshot?=null
    private var quotaReadMs=0L
    private fun currentQuota():RouteQuotaSnapshot{
        val now=SystemClock.elapsedRealtime()
        val old=quotaSnapshot
        if(old!=null && now-quotaReadMs in 0L..1500L)return old
        return routeBudget.snapshot().also{quotaSnapshot=it;quotaReadMs=now}
    }
    private fun automaticQuotaBlock():String? =
        if(BuildConfig.FYT7870_HEAD_UNIT)currentQuota().blockedReason(true) else null
    private lateinit var trafficOfferButton:Button
    private var trafficCheckPending=false
    private var trafficLastCheck=0L
    private var trafficEpoch=0
    private var mapForeground=false
    private var trafficEta:TrafficRoutingPolicy.Eta?=null
    private data class TrafficOffer(val route:RoutingEngine.Route,
        val current:RoutingEngine.Route,val origin:RoutingEngine.Point,
        val created:Long,val saving:Int,val approximate:Boolean)
    private var trafficOffer:TrafficOffer?=null
    private var latestDisplayed:State.NavFix?=null
    private var latestSpeedKmh:Double?=null
    private var displayHeading:Double?=null
    private var goal:Marker?=null
    private var active=false
    private var fetching=false
    private var followCar=true
    // Cancel pending route previews when the selected route or mode changes.
    private var routePreviewRequest=0
    private var searchRequest=0
    private val tracker=RouteOdometer()
    private val blue=Color.rgb(26,115,232)
    private val dark=Color.rgb(32,33,36)
    private val tint=Color.rgb(18,23,32)
    // Match the local JSON base geometry color for missing/unloaded tiles.
    private val mapTileBackground=Color.rgb(35,43,57)
    private val glass=Color.argb(211,23,30,42)
    private val glassButton=Color.argb(189,37,47,65)
    private val lightText=Color.rgb(239,244,252)
    private val mutedText=Color.rgb(167,182,202)

    private fun dp(n:Int)=(resources.displayMetrics.density*n+0.5f).toInt()
    private fun rounded(color:Int,radius:Int=22)=GradientDrawable().apply {
        setColor(color)
        cornerRadius=dp(radius).toFloat()
        setStroke(dp(1),Color.argb(65,197,211,230))
    }
    private fun button(text:String,background:Int,foreground:Int=lightText,
                       action:()->Unit)=Button(this).apply {
        this.text=text
        isAllCaps=false
        textSize=15f
        setTextColor(foreground)
        this.background=rounded(Color.argb(if(background==blue)215 else 198,
            Color.red(background),Color.green(background),Color.blue(background)),22)
        minHeight=dp(47)
        setPadding(dp(12),0,dp(12),0)
        elevation=dp(2).toFloat()
        setOnClickListener{action()}
    }
    private fun surface()=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        background=rounded(glass,24)
        elevation=dp(6).toFloat()
        setPadding(dp(12),dp(9),dp(12),dp(10))
    }
    private fun showError(message:String) {
        if(::status.isInitialized)status.text=message
        Toast.makeText(this,message,Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(mapTileBackground))
        window.statusBarColor=tint
        window.navigationBarColor=Color.BLACK
        // White battery, clock and notification icons over dark status bar.
        window.decorView.systemUiVisibility=0
        if(BuildConfig.FYT7870_HEAD_UNIT && !fytCapabilities.googleServices) {
            // Google Maps SDK depends on GMS; do not display an unexplained
            // blank map or pretend the location engine is running.
            val page=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL
                setBackgroundColor(tint)
                setPadding(dp(36),dp(30),dp(36),dp(16))
            }
            page.addView(TextView(this).apply {
                text="FYT 7870 · нужны Google Play Services"
                textSize=25f
                setTextColor(lightText)
                setTypeface(null,Typeface.BOLD)
            })
            page.addView(TextView(this).apply {
                text="Google Maps SDK не запустится без работающих сервисов Google. "+
                    "Проверь прошивку FYT, наличие Google Play Services и подключение к Интернету. "+
                    "Установка этой APK не устанавливает сервисы Google автоматически."
                textSize=16f
                setTextColor(mutedText)
                setPadding(0,dp(17),0,dp(17))
            })
            page.addView(button("Диагностика OBD и датчиков",blue){
                startActivity(Intent(this,MainActivity::class.java))
            })
            setContentView(page)
            return
        }
        if(!BuildConfig.GOOGLE_MAPS_CONFIGURED || BuildConfig.GOOGLE_ROUTES_KEY.isBlank()) {
            val message=TextView(this).apply {
                text="Для Google Maps нужны действующие ключи Maps SDK for Android и Routes API."
                textSize=19f
                setPadding(dp(20),dp(60),dp(20),dp(20))
            }
            setContentView(message)
            return
        }

        val root=FrameLayout(this)
        root.isFocusableInTouchMode=true
        root.requestFocus()
        root.setBackgroundColor(tint)
        // Android 15+ edge-to-edge is enforced. The map begins BELOW the
        // status bar (battery/notifications) and ends above gesture navigation.
        root.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom)
            insets
        }
        // Set the actual renderer's tile background BEFORE creating its
        // surface. A View background alone does not affect GL tile gaps.
        val mapOptions=GoogleMapOptions()
            .mapType(GoogleMap.MAP_TYPE_NORMAL)
            .backgroundColor(mapTileBackground)
            .mapColorScheme(MapColorScheme.DARK)
        mapView=MapView(this,mapOptions).apply {
            setBackgroundColor(mapTileBackground)
        }
        mapView.onCreate(savedInstanceState)
        root.addView(mapView,FrameLayout.LayoutParams(-1,-1))
        mapView.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,orr,ob ->
            if(r-l!=orr-ol || b-t!=ob-ot)updateMapPadding()
        }

        // Search sits directly on Google map, styled as a floating Google-like pill.
        searchBar=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            background=rounded(glass,28)
            elevation=dp(7).toFloat()
            setPadding(dp(9),dp(2),dp(8),dp(2))
            setOnClickListener { showSearchDropdown() }
        }
        searchField=EditText(this).apply {
            hint="Поиск адреса или места"
            setSingleLine(true)
            textSize=16f
            setTextColor(lightText)
            setHintTextColor(mutedText)
            background=null
            imeOptions=EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(8),0,dp(8),0)
            setOnClickListener { showSearchDropdown() }
            setOnFocusChangeListener { _,focused ->
                if(focused)post { if(hasFocus())showSearchDropdown() }
            }
            setOnEditorActionListener { _,id,_ ->
                if(id==EditorInfo.IME_ACTION_SEARCH){search();true}else false
            }
        }
        searchBar.addView(searchField,LinearLayout.LayoutParams(0,dp(54),1f))
        val microphone=button("🎙",glassButton,lightText){startVoiceSearch()}
        microphone.setOnLongClickListener { chooseVoiceLanguage();true }
        microphone.textSize=22f
        microphone.contentDescription="Голосовой поиск адреса или места"
        searchBar.addView(microphone,LinearLayout.LayoutParams(dp(46),dp(46)).apply {
            marginStart=dp(8);marginEnd=dp(10)
        })
        val searchIcon=button("⌕",glassButton,lightText){search()}
        searchIcon.textSize=25f
        searchIcon.contentDescription="Найти адрес или место"
        searchBar.addView(searchIcon,LinearLayout.LayoutParams(dp(46),dp(46)))
        maneuverGlyph=TextView(this).apply {
            text="↑";textSize=36f;setTextColor(Color.WHITE)
            gravity=Gravity.CENTER
        }
        maneuverTitle=TextView(this).apply {
            text="Продолжай движение";textSize=17f;setTextColor(Color.WHITE)
            setTypeface(null,Typeface.BOLD);maxLines=2
        }
        maneuverDistance=TextView(this).apply {
            text="";textSize=14f;setTextColor(Color.WHITE)
        }
        maneuverCard=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            background=rounded(Color.argb(224,25,94,179),16)
            elevation=dp(5).toFloat()
            setPadding(dp(10),dp(6),dp(12),dp(6))
            visibility=View.GONE
            addView(maneuverGlyph,LinearLayout.LayoutParams(dp(56),dp(61)))
            addView(LinearLayout(this@GoogleDrMapActivity).apply {
                orientation=LinearLayout.VERTICAL
                addView(maneuverTitle)
                addView(maneuverDistance)
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        trafficOfferButton=button("Быстрее",blue,lightText){acceptTrafficOffer()}.apply {
            visibility=View.GONE
            textSize=14f
        }
        placeTitle=TextView(this).apply{
            setTextColor(lightText);textSize=15f;setTypeface(null,Typeface.BOLD)
            maxLines=2
        }
        placeRepeat=button("Искать в этой области",blue,lightText){
            searchField.setText(placeQuery)
            search(areaOnly=true)
        }.apply{visibility=View.GONE;textSize=15f}
        placeRows=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val placeScroll=ScrollView(this).apply{
            isFillViewport=false
            addView(placeRows,FrameLayout.LayoutParams(-1,-2))
        }
        placePanel=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            background=rounded(dark,16)
            setPadding(dp(10),dp(6),dp(10),dp(6))
            elevation=dp(7).toFloat()
            visibility=View.GONE
            addView(LinearLayout(this@GoogleDrMapActivity).apply{
                gravity=Gravity.CENTER_VERTICAL
                addView(placeTitle,LinearLayout.LayoutParams(0,-2,1f))
                addView(button("✕",glassButton,lightText){
                    ++searchRequest
                    clearPlaceResults()
                },LinearLayout.LayoutParams(dp(44),dp(44)))
            })
            addView(placeRepeat,LinearLayout.LayoutParams(-1,dp(44)))
            addView(placeScroll,LinearLayout.LayoutParams(-1,
                dp((resources.configuration.screenHeightDp*0.32).toInt().coerceIn(110,330))))
        }
        val top=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            addView(searchBar,LinearLayout.LayoutParams(-1,dp(58)))
            addView(placePanel,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6)})
            addView(maneuverCard,LinearLayout.LayoutParams(-1,-2).apply {
                topMargin=dp(10)
            })
            addView(trafficOfferButton,LinearLayout.LayoutParams(-1,-2).apply {
                topMargin=dp(6)
            })
        }
        val topParams=FrameLayout.LayoutParams(
            if(widescreen)fytPanelWidth() else -1,-2,Gravity.TOP).apply {
            setMargins(dp(if(widescreen)18 else 12),dp(9),dp(12),0)
        }
        root.addView(top,topParams)
        if(widescreen)fytTopPanel=top

        val rightControls=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.RIGHT
        }
        val locate=button("◎",glassButton,lightText){centerOnCar()}
        locate.textSize=27f
        rightControls.addView(locate,LinearLayout.LayoutParams(dp(54),dp(54)))
        val gear=button("⚙",glassButton,lightText) {
            startActivity(Intent(this,MainActivity::class.java))
        }
        gear.textSize=23f
        val gearParams=LinearLayout.LayoutParams(dp(54),dp(54)).apply{topMargin=dp(10)}
        rightControls.addView(gear,gearParams)
        buildings3dButton=button("3D",glassButton,lightText) {
            toggleBuildings3dPreview()
        }.apply {
            contentDescription="3D обзор зданий: приблизить карту и наклонить"
            textSize=16f
        }
        rightControls.addView(buildings3dButton,
            LinearLayout.LayoutParams(dp(54),dp(54)).apply{topMargin=dp(10)})
        soundButton=button("✕",glassButton,lightText) {
            voiceEnabled=!voiceEnabled
            if(!voiceEnabled)speech?.stop()
            soundButton.text=if(voiceEnabled)"♫" else "✕"
            Toast.makeText(this,if(voiceEnabled)"Голос включён"
                else "Голос выключен",Toast.LENGTH_SHORT).show()
        }
        val soundParams=LinearLayout.LayoutParams(dp(54),dp(54)).apply {
            topMargin=dp(10)
        }
        rightControls.addView(soundButton,soundParams)
        // This chip remains visible before and during guidance. It shows
        // actual GPS speed only when GNSS is accepted; otherwise fresh OBD.
        speedNumber=TextView(this).apply {
            text="—";textSize=37f
            setTypeface(null,Typeface.BOLD)
            setTextColor(lightText)
            gravity=Gravity.CENTER
            includeFontPadding=false
        }
        speedSourceLabel=TextView(this).apply {
            text="НЕТ ДАННЫХ";textSize=12f
            setTypeface(null,Typeface.BOLD)
            setTextColor(mutedText)
            gravity=Gravity.CENTER
            includeFontPadding=false
        }
        val speedUnit=TextView(this).apply {
            text="км/ч";textSize=12f;setTextColor(mutedText)
            gravity=Gravity.CENTER
            includeFontPadding=false
        }
        speedBadgeBackground=rounded(glass,10)
        val speedBadge=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            background=speedBadgeBackground
            elevation=dp(4).toFloat()
            setPadding(dp(6),dp(8),dp(6),dp(8))
            isClickable=true
            isFocusable=true
            contentDescription="Скорость движения и источник данных"
            setOnClickListener {
                val gps=State.gpsSpeedKmh
                val obd=State.obdSpeedKmh()
                val description="Сейчас: "+displayedSpeedSource+
                    "\nGPS: "+(gps?.let { String.format(Locale.getDefault(),"%.0f км/ч",it) }
                        ?:"нет данных")+
                    "\nOBD: "+(obd?.let { String.format(Locale.getDefault(),"%.0f км/ч",it) }
                        ?:"нет данных")+
                    "\nДля выбора используются только свежие данные. " +
                    "При потере или недостоверности GPS приоритет у OBD."
                AlertDialog.Builder(this@GoogleDrMapActivity)
                    .setTitle("Источник скорости")
                    .setMessage(description)
                    .setPositiveButton("Понятно",null).show()
            }
            addView(speedNumber)
            addView(speedUnit)
            addView(speedSourceLabel)
        }
        val speedParams=LinearLayout.LayoutParams(dp(91),dp(86)).apply {
            topMargin=dp(11)
        }
        rightControls.addView(speedBadge,speedParams)
        if(widescreen){fytSpeedBadge=speedBadge;fytRightControls=rightControls}
        val rightParams=FrameLayout.LayoutParams(-2,-2,Gravity.RIGHT or Gravity.TOP).apply {
            setMargins(0,dp(if(widescreen)93 else 145),dp(14),0)
        }
        root.addView(rightControls,rightParams)

        val bottom=surface()
        bottomPanel=bottom
        status=TextView(this).apply {
            text="Найди место или коснись точки на карте"
            setTextColor(lightText)
            textSize=16f
            setTypeface(null,Typeface.BOLD)
            setPadding(dp(5),dp(3),dp(5),dp(4))
        }
        direction=TextView(this).apply {
            text="Google Maps · GPS + OBD + гироскоп + сеть"
            setTextColor(mutedText)
            textSize=13f
            setPadding(dp(5),0,dp(5),dp(9))
        }
        bottom.addView(status)
        bottom.addView(direction)
        hardwareStatus=TextView(this).apply{
            text=if(BuildConfig.FYT7870_HEAD_UNIT)
                fytCapabilities.summary else ""
            textSize=11f
            setTextColor(mutedText)
            setPadding(dp(5),0,dp(5),dp(5))
            visibility=if(BuildConfig.FYT7870_HEAD_UNIT)View.VISIBLE else View.GONE
            maxLines=2
        }
        bottom.addView(hardwareStatus)
        tripRow=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            visibility=View.GONE
            tag="tripRow"
            setPadding(0,if(widescreen)0 else dp(3),
                0,if(widescreen)0 else dp(8))
        }
        fun tripCell(caption:String):TextView {
            val column=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER
            }
            val label=TextView(this).apply {
                text=caption;textSize=12f;setTextColor(mutedText)
                gravity=Gravity.CENTER
            }
            val value=TextView(this).apply {
                text="—";textSize=20f;setTextColor(lightText)
                setTypeface(null,Typeface.BOLD);gravity=Gravity.CENTER
            }
            column.addView(value)
            column.addView(label)
            tripRow.addView(column,LinearLayout.LayoutParams(0,-2,1f))
            return value
        }
        etaValue=tripCell("Прибытие")
        remainingValue=tripCell("Осталось")
        speedValue=tripCell("км/ч")
        if(!widescreen)bottom.addView(tripRow)
        else (speedValue.parent as View).visibility=View.GONE
        routeOptions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        routesRow=HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            addView(routeOptions)
            visibility=View.GONE
        }
        bottom.addView(routesRow,LinearLayout.LayoutParams(-1,dp(57)))
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        regularActions=actions
        originButton=button("Точка старта",glassButton){onOriginButton()}
        destinationButton=button("Точка финиша",glassButton){enterDestinationMode()}
        routeButton=button("Маршрут",blue){plan()}
        startButton=button("Поехали",blue){startGuidance()}
        stopButton=button("Завершить",glassButton,lightText){stopGuidance()}
        val pointActions=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            addView(originButton,LinearLayout.LayoutParams(0,dp(49),1f).apply{rightMargin=dp(7)})
            addView(destinationButton,LinearLayout.LayoutParams(0,dp(49),1f))
        }
        originButton.tag=pointActions
        bottom.addView(pointActions,LinearLayout.LayoutParams(-1,dp(49)).apply{bottomMargin=dp(7)})
        actions.addView(routeButton,LinearLayout.LayoutParams(0,dp(49),1f))
        val action2=LinearLayout.LayoutParams(0,dp(49),1f).apply{leftMargin=dp(8)}
        actions.addView(startButton,action2)
        if(widescreen){
            // Compact left HUD: [Finish] [ETA] [Remaining]. Speed is above it.
            // The turn instructions remain in the floating top card.
            fytGuidanceRow=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                visibility=View.GONE
                tag="fytGuidanceRow"
                stopButton.minWidth=0
                stopButton.setMinimumWidth(0)
                stopButton.setPadding(dp(5),0,dp(5),0)
                addView(stopButton,LinearLayout.LayoutParams(0,dp(50),1.2f).apply{
                    rightMargin=dp(6)
                })
                addView(tripRow,LinearLayout.LayoutParams(0,dp(53),2f))
            }
            bottom.addView(fytGuidanceRow,LinearLayout.LayoutParams(-1,dp(53)))
        }else {
            actions.addView(stopButton,LinearLayout.LayoutParams(0,dp(49),1f))
        }
        bottom.addView(actions)
        val bottomParams=FrameLayout.LayoutParams(
            if(widescreen)fytPanelWidth() else -1,-2,Gravity.BOTTOM or Gravity.LEFT).apply {
            setMargins(dp(if(widescreen)18 else 12),0,dp(12),dp(12))
        }
        if(!widescreen)root.addView(bottom,bottomParams)
        if(widescreen) {
            // Restore the three useful route/status notices ABOVE the compact
            // one-row Finish / ETA / Remaining / Speed bar.
            val notice=surface().apply {
                setPadding(dp(14),dp(4),dp(14),dp(4))
                visibility=View.GONE
            }
            fytNoticeStatus=TextView(this).apply {
                textSize=15f
                setTypeface(null,Typeface.BOLD)
                setTextColor(lightText)
                maxLines=2
            }
            fytNoticeDirection=TextView(this).apply {
                textSize=13f
                setTextColor(mutedText)
                maxLines=2
            }
            fytNoticeHardware=TextView(this).apply {
                textSize=11f
                setTextColor(mutedText)
                maxLines=2
            }
            notice.addView(fytNoticeStatus)
            notice.addView(fytNoticeDirection)
            notice.addView(fytNoticeHardware)
            // Keep speed, notices and trip actions in one measured column.
            // Its height follows the actual text, so panels cannot overlap.
            val column=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                addView(notice,LinearLayout.LayoutParams(-1,-2).apply {
                    bottomMargin=dp(5)
                })
                addView(bottom,LinearLayout.LayoutParams(-1,-2))
            }
            root.addView(column,bottomParams)
            fytLeftColumn=column
            fytNoticeBanner=notice
        }
        setContentView(root)
        manualOrigin=loadManualOrigin()
        buildings3dEnabled=buildings3dPrefs.getBoolean("enabled",true)
        updateBuildings3dButton()
        restoreRouteSession()
        updateButtons()

        mapView.getMapAsync { google ->
            map=google
            // Map type was configured before creation. Do not reset tiles
            // by switching the base map type again on readiness.
            // Keep the original local JSON palette; native dark is a fallback.
            google.isTrafficEnabled=BuildConfig.FYT7870_HEAD_UNIT && trafficPrefs.trafficEnabled
            // This is an actual geometry layer toggle, not merely a tilt setting.
            google.isBuildingsEnabled=buildings3dEnabled
            google.uiSettings.isTiltGesturesEnabled=true
            // Local JSON style, so dark map works without a cloud Map ID.
            val styled=runCatching {
                google.setMapStyle(MapStyleOptions.loadRawResourceStyle(
                    this,R.raw.google_night_map))
            }.getOrDefault(false)
            if(!styled) {
                google.setMapColorScheme(MapColorScheme.DARK)
                State.message="Тёмная карта: используется встроенный тёмный стиль"
            }
            google.uiSettings.isMyLocationButtonEnabled=false
            google.uiSettings.isMapToolbarEnabled=false
            google.uiSettings.isCompassEnabled=true
            google.uiSettings.isZoomControlsEnabled=false
            // Keep Google logo/attributions visible ABOVE the route panel.
            paddedMode=null
            updateMapPadding()
            google.setOnMapClickListener {
                selectMapPoint(it.latitude,it.longitude,"Точка на карте")
            }
            google.setOnMapLongClickListener {
                selectMapPoint(it.latitude,it.longitude,"Точка на карте")
            }
            google.setOnPoiClickListener { poi ->
                selectMapPoint(poi.latLng.latitude,poi.latLng.longitude,poi.name)
            }
            google.setOnMarkerClickListener { marker ->
                val hit=marker.tag as? PlaceHit
                if(hit!=null){
                    choosePlace(hit)
                    true
                }else if(!active && (pickingOrigin || pickingDestination)){
                    selectMapPoint(marker.position.latitude,marker.position.longitude,
                        marker.title?:"Точка на карте")
                    true
                }else false
            }
            google.setOnPolylineClickListener { poly ->
                val index=polylines.indexOf(poly)
                if(index>=0 && !active && !pickingOrigin && !pickingDestination)chooseRoute(index)
            }
            google.setOnCameraMoveStartedListener { reason ->
                if(reason==GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE){
                    followCar=false
                    if(placesShowing){
                        placeMapMoved=true
                    }
                }
            }
            google.setOnCameraIdleListener {
                if(placesShowing && placeMapMoved && !placeLoading)
                    placeRepeat.visibility=View.VISIBLE
            }
            updateOriginMarker()
            val snapshot=restoredSnapshot
            if(snapshot!=null){
                val d=snapshot.route.destination
                goal=google.addMarker(MarkerOptions().position(LatLng(d.lat,d.lon))
                    .title("Цель сохранённого маршрута"))
                drawRoutes()
                showRouteOptions()
                updateButtons()
                val cached=snapshot.pose
                if(cached!=null) {
                    car=google.addMarker(MarkerOptions()
                        .position(LatLng(cached.lat,cached.lon))
                        .icon(arrowIcon()).anchor(0.5f,0.5f).flat(true)
                        .alpha(0.88f)
                        .rotation((snapshot.bearing?:0.0).toFloat())
                        .title("Последняя сохранённая позиция — может быть устаревшей"))
                }
                if(snapshot.active && cached!=null){
                    val fix=State.NavFix(cached.lat,cached.lon,snapshot.bearing,
                        150f,"Сохранённая позиция",0L)
                    val prog=snapshot.route.progressAt(tracker.progressMeters)
                    moveGuidanceCamera(fix,snapshot.route,prog,null)
                }else if(snapshot.active)focusGuidanceStart(snapshot.route)
                else orientRoutePreview(snapshot.route)
            }else {
                val f=bestPositionForMap(SystemClock.elapsedRealtime())
                if(f!=null){
                    initialPositionCentered=true
                    initialPositionAccuracy=f.accuracy
                    google.moveCamera(CameraUpdateFactory.newLatLngZoom(
                        LatLng(f.lat,f.lon),roughZoom(f.accuracy)))
                    updateAccuracyCircle(f)
                }else{
                    // A neutral country-level view, not a fabricated fix
                    // at the center of Kyiv.
                    google.moveCamera(CameraUpdateFactory.newLatLngZoom(
                        LatLng(49.0,31.5),6f))
                    status.text="Определяю положение: GPS, Wi-Fi, сотовая сеть..."
                }
            }
            mapLinkReady=true
            consumeMapLink()
        }
        speech=TextToSpeech(this) { code ->
            speechReady=code==TextToSpeech.SUCCESS
            if(speechReady)speech?.language=Locale("ru","RU")
        }
        ensurePermissionsAndMonitoring()
    }

    private fun hasLocationPermission():Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==
            PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==
            PackageManager.PERMISSION_GRANTED

    /** A weak network/cell estimate can locate the map but not drive navigation. */
    private fun manualPreviewFix(now:Long=SystemClock.elapsedRealtime()):State.NavFix? {
        if(active)return null
        val origin=manualOrigin?:return null
        // Only our map marker and camera use this user-picked location.
        // Never write it to State.navFix or the system's GPS provider.
        return State.NavFix(origin.lat,origin.lon,null,25f,
            "Ручная точка старта",now)
    }

    private fun bestPositionForMap(now:Long):State.NavFix? {
        manualPreviewFix(now)?.let{return it}
        val accepted=State.navFix?.takeIf {
            now-it.elapsedMs in 0L..12000L &&
                !it.source.contains("Ручн") &&
                !GpsSpoofGuard.isLima(it.lat,it.lon)
        }
        val rough=State.approximateFix?.takeIf {
            ApproximateFixStore.usable(it,now)
        }
        return accepted?:rough
    }

    private fun roughZoom(metres:Float):Float=when {
        metres<=30f -> 17f
        metres<=120f -> 15.6f
        metres<=450f -> 14f
        metres<=1500f -> 12.6f
        metres<=5000f -> 10.7f
        metres<=15000f -> 9.3f
        metres<=50000f -> 7.7f
        else -> 6.4f
    }

    private fun maybeCenterStartupPosition(fix:State.NavFix) {
        val g=map?:return
        if(active || manualOrigin!=null || !followCar || destination!=null ||
            fetching || !ApproximateFixStore.usable(fix))return
        val newAccuracy=fix.accuracy
        if(initialPositionCentered &&
            newAccuracy>=initialPositionAccuracy*0.65f)return
        initialPositionCentered=true
        initialPositionAccuracy=newAccuracy
        g.animateCamera(CameraUpdateFactory.newLatLngZoom(
            LatLng(fix.lat,fix.lon),roughZoom(fix.accuracy)),700,null)
    }

    private fun updateAccuracyCircle(fix:State.NavFix?) {
        val g=map?:return
        // A manually chosen position has no measured GPS accuracy.
        if(fix==null || fix.source=="Ручная точка старта" ||
            !ApproximateFixStore.usable(fix)){
            accuracyCircle?.isVisible=false
            return
        }
        val p=LatLng(fix.lat,fix.lon)
        val drDrift=if(State.dr && fix.source.contains("OBD"))
            State.driftMeters.coerceAtLeast(0.0) else 0.0
        // In DR mode also visualize the growing estimated inertial drift;
        // network/GPS radius is still Android's reported uncertainty.
        val radius=max(fix.accuracy.toDouble(),drDrift).coerceIn(5.0,100_000.0)
        val fill=Color.argb(20,98,181,255)
        val border=Color.argb(66,145,205,255)
        val old=accuracyCircle
        if(old==null)accuracyCircle=g.addCircle(CircleOptions()
            .center(p).radius(radius).fillColor(fill)
            .strokeColor(border).strokeWidth(dp(1).toFloat())
            .clickable(false).zIndex(0.2f))
        else {
            old.center=p
            old.radius=radius
            old.isVisible=true
        }
    }

    private fun onApproximateStartupFix(fix:State.NavFix) {
        if(!::status.isInitialized || active || pickingOrigin || pickingDestination ||
            manualOrigin!=null || destination!=null || isFinishing || isDestroyed)return
        val now=SystemClock.elapsedRealtime()
        val current=bestPositionForMap(now)?:fix
        if(current.source.startsWith("Примерно")) {
            status.text="Положение примерно · ±"+
                formatDistance(current.accuracy.toDouble())
            direction.text="По Wi-Fi/сотовой сети или системному кэшу; " +
                "круг показывает заявленную Android погрешность"
        }
        updateAccuracyCircle(current)
        maybeCenterStartupPosition(current)
    }

    private fun ensurePermissionsAndMonitoring() {
        // Request BOTH permissions: Android 12+ may grant approximate
        // location even when precise access is declined.
        val required=arrayListOf<String>()
        if(!hasLocationPermission()){
            required.add(Manifest.permission.ACCESS_FINE_LOCATION)
            required.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        for(permission in arrayOf(Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN)) {
            if(checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)
                required.add(permission)
        }
        if(Build.VERSION.SDK_INT>=33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=
                PackageManager.PERMISSION_GRANTED)
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing=required
        if(missing.isNotEmpty())requestPermissions(missing.toTypedArray(),492)
        else {
            startupProbe.start()
            startMonitoring()
        }
    }
    private fun startMonitoring(){
        try {
            startForegroundService(Intent(this,NavService::class.java)
                .setAction(NavService.MONITOR))
        }catch(e:Exception){showError("Мониторинг GPS/OBD: "+(e.localizedMessage?:"ошибка"))}
    }
    override fun onRequestPermissionsResult(requestCode:Int,
                permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==492){
            if(hasLocationPermission()){
                startupProbe.start()
                startMonitoring()
            }else showError("Разреши хотя бы приблизительную геолокацию для поиска положения")
        }
    }

    /** Floating menu stays inside the Google Maps search bar, not a new map. */
    private fun showSearchDropdown() {
        if(active || !::searchBar.isInitialized || isFinishing || isDestroyed)return
        if(searchPopup?.isShowing==true)return
        if(searchBar.width<=0)return
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=rounded(glass,18)
            elevation=dp(10).toFloat()
            setPadding(dp(8),dp(7),dp(8),dp(7))
        }
        fun heading(title:String) {
            panel.addView(TextView(this).apply {
                text=title
                textSize=12f
                setTextColor(mutedText)
                setPadding(dp(13),dp(9),dp(6),dp(5))
            })
        }
        fun entry(title:String,subtitle:String?=null,action:()->Unit) {
            val item=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                background=rounded(glassButton,12)
                setPadding(dp(13),dp(8),dp(10),dp(8))
                isClickable=true
                isFocusable=true
                setOnClickListener {
                    searchPopup?.dismiss()
                    searchPopup=null
                    action()
                }
            }
            item.addView(TextView(this).apply {
                text=title
                textSize=15f
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                setTextColor(lightText)
            })
            if(!subtitle.isNullOrBlank())item.addView(TextView(this).apply {
                text=subtitle
                textSize=12f
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                setTextColor(mutedText)
            })
            panel.addView(item,LinearLayout.LayoutParams(-1,-2).apply {
                bottomMargin=dp(5)
            })
        }
        val saved=searchPrefs.homeAddress
        heading("ИЗБРАННОЕ")
        if(saved.isNotBlank()){
            entry("⌂  Дом",saved){
                searchField.setText(saved)
                searchField.setSelection(saved.length)
                search()
            }
            entry("✎  Изменить адрес дома"){editHomeAddress()}
        }else{
            entry("⌂  Дом","Добавить постоянный адрес дома"){
                editHomeAddress()
            }
        }
        heading("ПОСЛЕДНИЕ ПОИСКИ")
        val recent=searchPrefs.recent()
        if(recent.isEmpty()) {
            panel.addView(TextView(this).apply {
                text="Пока нет сохранённых поисков"
                textSize=13f
                setTextColor(mutedText)
                setPadding(dp(13),dp(8),dp(10),dp(12))
            })
        }else for(query in recent){
            entry("◷  "+query){
                searchField.setText(query)
                searchField.setSelection(query.length)
                search()
            }
        }
        val scroll=android.widget.ScrollView(this).apply {
            isFillViewport=false
            addView(panel)
        }
        val popup=PopupWindow(scroll,searchBar.width,
            WindowManager.LayoutParams.WRAP_CONTENT,false).apply {
            isOutsideTouchable=true
            inputMethodMode=PopupWindow.INPUT_METHOD_NEEDED
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            elevation=dp(10).toFloat()
            setBackgroundDrawable(rounded(glass,18))
        }
        searchPopup=popup
        popup.showAsDropDown(searchBar,0,dp(6))
    }

    /** The user owns the Home template; editing never uses GPS implicitly. */
    private fun editHomeAddress(){
        val editor=EditText(this).apply {
            hint="Город, улица, номер дома"
            setSingleLine(true)
            setText(searchPrefs.homeAddress)
            setTextColor(lightText)
            setHintTextColor(mutedText)
            setPadding(dp(16),dp(12),dp(16),dp(12))
            inputType=android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("Дом · постоянный адрес")
            .setMessage("Укажи адрес, который будет всегда доступен в поиске.")
            .setView(editor)
            .setPositiveButton("Сохранить"){_,_->
                val address=editor.text.toString().trim()
                if(address.length<4) {
                    showError("Адрес слишком короткий — введи улицу и номер дома")
                }else{
                    searchPrefs.homeAddress=address
                    Toast.makeText(this,"Адрес «Дом» сохранён",Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Удалить"){_,_->
                searchPrefs.homeAddress=""
                Toast.makeText(this,"Адрес «Дом» очищен",Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена",null)
            .show()
    }

    /** Uses the Android installed speech recognition UI, not a microphone
     * recorder in this app; the recognised address goes into normal search.
     */
    @Suppress("DEPRECATION")
    private fun chooseVoiceLanguage(){
        if(active)return
        AlertDialog.Builder(this).setTitle("Язык голосового поиска")
            .setItems(arrayOf("Українська","Русский","English")){_,n->
                startVoiceSearch(listOf("uk-UA","ru-RU","en-US")[n])
            }.setNegativeButton("Отмена",null).show()
    }

    private fun startVoiceSearch(language:String="uk-UA"){
        if(active)return
        searchPopup?.dismiss()
        val recognition=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                language)
            // Optional on newer recognizers; Android 13 providers may ignore these.
            putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION",true)
            putStringArrayListExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES",
                arrayListOf("uk-UA","ru-RU","en-US"))
            putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH","balanced")
            putStringArrayListExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES",
                arrayListOf("uk-UA","ru-RU","en-US"))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,8)
            putExtra(RecognizerIntent.EXTRA_PROMPT,
                "Назови адрес или место назначения")
        }
        try{
            startActivityForResult(recognition,voiceSearchRequestCode)
        }catch(_:Exception){
            showError("Голосовой ввод недоступен. Установи системный сервис распознавания речи.")
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=voiceSearchRequestCode || resultCode!=RESULT_OK)return
        val words=data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.map{it.trim()}?.filter{it.isNotBlank()}?.distinct().orEmpty()
        if(words.isEmpty()){
            chooseVoiceLanguage()
            return
        }
        searchField.setText(words.first())
        searchField.setSelection(words.first().length)
        search(words)
    }

    @Suppress("DEPRECATION")
    private fun search(voice:List<String> = emptyList(),areaOnly:Boolean=false,
                       forceAddress:Boolean=false) {
        searchPopup?.dismiss()
        val term=searchField.text.toString().trim()
        if(term.length<3){showError("Введи название или адрес");return}
        val request=++searchRequest
        status.text="Ищу: "+term
        val keyboard=getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(searchField.windowToken,0)
        searchField.clearFocus()
        // Coordinates and imported map links keep the established exact-address path.
        val coordinate=Regex("""^(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)$""")
            .matchEntire(term)
        if(coordinate!=null) {
            val lat=coordinate.groupValues[1].toDoubleOrNull()
            val lon=coordinate.groupValues[2].toDoubleOrNull()
            if(lat!=null && lon!=null && lat in -85.0..85.0 && lon in -180.0..180.0){
                selectMapPoint(lat,lon,term)
                searchPrefs.remember(term)
                return
            }
        }
        if(!forceAddress && !active && map!=null){
            searchPlaces(term,voice,request,areaOnly)
            return
        }
        clearPlaceResults()
        searchAddress(term,voice,request)
    }

    @Suppress("DEPRECATION")
    private fun searchAddress(term:String,voice:List<String>,request:Int){
        geocodeWorker.execute {
            val result=runCatching {
                require(Geocoder.isPresent()){"Системный поиск адресов недоступен"}
                val queries=(if(voice.isEmpty())listOf(term) else voice.take(5))
                val found=mutableListOf<android.location.Address>()
                for(query in queries){
                    for(lang in listOf("uk","ru","en")){
                        val matches=runCatching {
                            Geocoder(this,Locale(lang,"UA"))
                                .getFromLocationName(query,7).orEmpty()
                        }.getOrDefault(emptyList())
                        found.addAll(matches.filter{it.hasLatitude() && it.hasLongitude()})
                    }
                    if(found.isNotEmpty() && voice.isEmpty())break
                }
                found.distinctBy {
                    Pair(kotlin.math.round(it.latitude*100000),
                        kotlin.math.round(it.longitude*100000))
                }.take(15)
            }
            handler.post {
                if(isFinishing || isDestroyed || request!=searchRequest)return@post
                result.fold(onSuccess={addresses->
                    if(addresses.isEmpty()){
                        if(voice.isNotEmpty()) AlertDialog.Builder(this)
                            .setTitle("Адрес не найден")
                            .setItems(arrayOf("Повторить на украинском","Повторить на русском","Repeat in English")){_,n->
                                startVoiceSearch(listOf("uk-UA","ru-RU","en-US")[n])
                            }.setNegativeButton("Отмена",null).show()
                        else showError("Ничего не найдено. Укажи точку на карте.")
                        return@fold
                    }
                    val labels=addresses.map {
                        it.getAddressLine(0)?:it.featureName?:"Найденный адрес"
                    }.toTypedArray()
                    if(addresses.size==1){
                        selectMapPoint(addresses[0].latitude,addresses[0].longitude,labels[0])
                        searchPrefs.remember(labels[0])
                        return@fold
                    }
                    AlertDialog.Builder(this).setTitle("Выбери место")
                        .setItems(labels){_,n->
                            selectMapPoint(addresses[n].latitude,
                                addresses[n].longitude,labels[n])
                            searchPrefs.remember(term)
                        }.setNegativeButton("Отмена",null).show()
                    status.text="Выбери подходящий адрес"
                },onFailure={e->showError("Поиск адреса: "+(e.localizedMessage?:"ошибка"))})
            }
        }
    }
    private fun clearPlaceResults(){
        placeMarkers.forEach{it.remove()}
        placeMarkers.clear()
        placeQuery=""
        placeLoading=false
        placeMapMoved=false
        if(::placePanel.isInitialized){
            placeRows.removeAllViews()
            placeRepeat.visibility=View.GONE
            placePanel.visibility=View.GONE
            updateMapPadding()
        }
    }

    private fun choosePlace(hit:PlaceHit){
        val query=placeQuery
        if(query.isNotBlank())searchPrefs.remember(query)
        selectMapPoint(hit.point.latitude,hit.point.longitude,
            if(hit.address.isBlank())hit.name else hit.name+" · "+hit.address)
    }

    private fun searchPlaces(term:String,voice:List<String>,request:Int,areaOnly:Boolean){
        val google=map?:return
        val visibleBounds=google.projection.visibleRegion.latLngBounds
        val center=google.cameraPosition.target
        val useArea=areaOnly || !followCar
        val fix=bestPositionForMap(SystemClock.elapsedRealtime())
        val nearby=if(!useArea && fix!=null &&
            RoutingEngine.valid(RoutingEngine.Point(fix.lat,fix.lon)))
            LatLng(fix.lat,fix.lon) else center
        val quotaError=placesQuota.reserve()
        if(quotaError!=null){showError(quotaError);return}
        clearPlaceResults()
        followCar=false
        placeQuery=term
        placeLoading=true
        placeTitle.text="Ищу: "+term
        placePanel.visibility=View.VISIBLE
        updateMapPadding()
        val task=runCatching {
            // Only Pro fields: no paid ratings, opening hours, photos or details calls.
            val builder=SearchByTextRequest.builder(term,listOf(
                Place.Field.ID,Place.Field.DISPLAY_NAME,Place.Field.FORMATTED_ADDRESS,
                Place.Field.LOCATION)).setMaxResultCount(20)
            if(useArea){
                builder.setLocationRestriction(RectangularBounds.newInstance(
                    visibleBounds.southwest,visibleBounds.northeast))
            }else{
                builder.setLocationBias(CircularBounds.newInstance(nearby,15000.0))
            }
            placesClient.searchByText(builder.build())
        }.getOrElse{
            placeLoading=false
            placeTitle.text="Places недоступен"
            placeRepeat.visibility=View.VISIBLE
            showError("Поиск Google недоступен. Проверь подключение и ключ Places.")
            return
        }
        task.addOnSuccessListener(this){response->
            if(request!=searchRequest || isFinishing || isDestroyed || active)
                return@addOnSuccessListener
            placeLoading=false
            val reference=if(useArea)center else nearby
            val hits=response.places.mapNotNull{place->
                val point=place.location?:return@mapNotNull null
                if(useArea && !visibleBounds.contains(point))return@mapNotNull null
                PlaceHit(place.displayName?:place.formattedAddress?:"Место",
                    place.formattedAddress.orEmpty(),point)
            }.distinctBy{Pair(it.point,it.name)}.sortedBy{
                RoutingEngine.meters(RoutingEngine.Point(reference.latitude,reference.longitude),
                    RoutingEngine.Point(it.point.latitude,it.point.longitude))
            }
            if(hits.isEmpty()){
                if(!useArea && !placeMapMoved){
                    clearPlaceResults()
                    searchAddress(term,voice,request)
                }else{
                    placeTitle.text="В этой области ничего не найдено"
                    placeRepeat.visibility=View.VISIBLE
                }
                return@addOnSuccessListener
            }
            placeTitle.text="Найдено: "+hits.size
            searchPrefs.remember(term)
            hits.forEachIndexed{index,hit->
                val metres=RoutingEngine.meters(
                    RoutingEngine.Point(reference.latitude,reference.longitude),
                    RoutingEngine.Point(hit.point.latitude,hit.point.longitude))
                google.addMarker(MarkerOptions().position(hit.point)
                    .title(hit.name).snippet(hit.address)
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))
                    .zIndex(10f))?.let{marker->marker.tag=hit;placeMarkers.add(marker)}
                val row=LinearLayout(this).apply{
                    orientation=LinearLayout.VERTICAL
                    setPadding(dp(8),dp(8),dp(8),dp(8))
                    setBackgroundColor(if(index%2==0)glassButton else dark)
                    isClickable=true
                    setOnClickListener{choosePlace(hit)}
                    addView(TextView(this@GoogleDrMapActivity).apply{
                        text=(index+1).toString()+". "+hit.name
                        textSize=16f;setTextColor(lightText);setTypeface(null,Typeface.BOLD)
                    })
                    addView(TextView(this@GoogleDrMapActivity).apply{
                        text=formatDistance(metres)+(if(useArea)" от центра карты" else " от тебя")+
                            (if(hit.address.isNotBlank())" · "+hit.address else "")
                        textSize=13f;setTextColor(mutedText);maxLines=3
                    })
                }
                placeRows.addView(row,LinearLayout.LayoutParams(-1,-2))
            }
            placeRepeat.visibility=if(placeMapMoved)View.VISIBLE else View.GONE
            if(!useArea && !placeMapMoved){
                mapView.post{
                    if(request!=searchRequest || !placesShowing || placeMapMoved || active)
                        return@post
                    runCatching{
                        if(hits.size==1)google.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(hits.first().point,16f))
                        else{
                            val bounds=LatLngBounds.Builder()
                            hits.forEach{bounds.include(it.point)}
                            google.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(),dp(32)))
                        }
                    }
                }
            }
        }.addOnFailureListener(this){
            if(request!=searchRequest || isFinishing || isDestroyed || active)
                return@addOnFailureListener
            placeLoading=false
            placeTitle.text="Google не вернул результаты"
            placeRepeat.visibility=View.VISIBLE
            // No automatic retries or extra billed calls. Address search is
            // still available via the existing geocoder when Places is unavailable.
            if(!useArea && !placeMapMoved){
                clearPlaceResults()
                searchAddress(term,voice,request)
                Toast.makeText(this,"Places недоступен, ищу адрес",Toast.LENGTH_LONG).show()
            }else showError("Поиск в области не выполнен. Проверь сеть и квоту Places.")
        }
    }

    private fun loadManualOrigin():RoutingEngine.Point? {
        if(!originPrefs.contains("lat") || !originPrefs.contains("lon"))return null
        val point=RoutingEngine.Point(
            Double.fromBits(originPrefs.getLong("lat",0)),
            Double.fromBits(originPrefs.getLong("lon",0)))
        return point.takeIf{RoutingEngine.valid(it)}
    }
    private fun saveManualOrigin(point:RoutingEngine.Point?){
        val edit=originPrefs.edit()
        if(point==null)edit.remove("lat").remove("lon")
        else edit.putLong("lat",point.lat.toBits()).putLong("lon",point.lon.toBits())
        edit.apply()
    }
    private fun updateOriginMarker(){
        originMarker?.remove()
        originMarker=null
        if(active)return
        val p=manualOrigin?:return
        originMarker=map?.addMarker(MarkerOptions()
            .position(LatLng(p.lat,p.lon))
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
            .title("Ручная точка старта").zIndex(15f))
    }
    private fun invalidateRoutes(){
        ++routeRequestId
        ++routePreviewRequest
        fetching=false
        if(::routeButton.isInitialized)routeButton.isEnabled=true
        candidates=emptyList()
        chosen=0
        session.clear()
        restoredSnapshot=null
        State.currentGoogleRoute=null
        State.gpsFilterRoutePoints=emptyList()
        clearRoutes()
    }
    private fun closeSearchForMap(){
        searchPopup?.dismiss()
        searchPopup=null
        if(::searchField.isInitialized){
            val keyboard=getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.hideSoftInputFromWindow(searchField.windowToken,0)
            searchField.clearFocus()
        }
    }

    private fun enterDestinationMode(){
        if(active)return
        ++searchRequest
        clearPlaceResults()
        pickingOrigin=false
        pickingDestination=true
        followCar=false
        closeSearchForMap()
        map?.stopAnimation()
        status.text="Укажи конечную точку на карте"
        direction.text="Нажми на нужное место или найди адрес. GPS не требуется."
        updateButtons()
    }

    private fun enterOriginMode(){
        if(active)return
        ++searchRequest
        clearPlaceResults()
        pickingDestination=false
        pickingOrigin=true
        followCar=false
        closeSearchForMap()
        status.text="Укажи точку старта на карте"
        direction.text="Нажми на карте нужное место или найди адрес в строке поиска."
        updateButtons()
    }
    private fun onOriginButton(){
        if(active)return
        if(pickingOrigin){
            pickingOrigin=false
            status.text="Выбор точки старта отменён"
            direction.text=if(manualOrigin!=null)
                "Ручная точка сохранена · можно строить маршрут"
                else "Старт определяется по GPS и сети"
            updateButtons()
        }else if(manualOrigin==null)enterOriginMode()
        else AlertDialog.Builder(this).setTitle("Точка старта")
            .setItems(arrayOf("Выбрать другую точку на карте",
                "Вернуться к GPS / Wi-Fi / сети")){_,choice->
                if(choice==0)enterOriginMode()
                else{
                    manualOrigin=null
                    saveManualOrigin(null)
                    updateOriginMarker()
                    invalidateRoutes()
                    if(latestDisplayed?.source=="Ручная точка старта"){
                        latestDisplayed=null
                        cancelCarAnimation()
                        car?.remove()
                        car=null
                        displayHeading=null
                    }
                    followCar=true
                    val fresh=bestPositionForMap(SystemClock.elapsedRealtime())
                    if(fresh!=null){
                        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(
                            LatLng(fresh.lat,fresh.lon),roughZoom(fresh.accuracy)),700,null)
                    }
                    status.text="Автоматическое определение старта"
                    direction.text="Выбери «Маршрут», чтобы рассчитать путь от GPS/сети."
                    updateButtons()
                }
            }.setNegativeButton("Отмена",null).show()
    }
    private fun selectMapPoint(lat:Double,lon:Double,label:String){
        clearPlaceResults()
        closeSearchForMap()
        if(pickingOrigin)selectOrigin(lat,lon)
        else selectDestination(lat,lon,label)
    }
    private fun selectOrigin(lat:Double,lon:Double){
        if(active)return
        val point=RoutingEngine.Point(lat,lon)
        if(!RoutingEngine.valid(point)){showError("Некорректная точка старта");return}
        ++searchRequest
        manualOrigin=point
        pickingOrigin=false
        pickingDestination=true
        saveManualOrigin(point)
        updateOriginMarker()
        invalidateRoutes()
        // Immediately move the vehicle marker; the periodic refresh must
        // retain this visual position until guidance starts or the user resets it.
        latestDisplayed=manualPreviewFix()
        // A deliberately selected location must apply immediately.
        cancelCarAnimation()
        val p=LatLng(point.lat,point.lon)
        if(car==null){
            car=map?.addMarker(MarkerOptions().position(p)
                .icon(arrowIcon()).anchor(0.5f,0.5f).flat(true)
                .alpha(0.88f).zIndex(12f)
                .title("Положение задано вручную · не GPS"))
        }else{
            car?.position=p
            car?.title="Положение задано вручную · не GPS"
        }
        followCar=false
        initialPositionCentered=true
        initialPositionAccuracy=25f
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(p,17.0f),750,null)
        status.text="Моё положение задано вручную"
        direction.text="Теперь укажи конечную точку на карте или через поиск. GPS не нужен."
        updateButtons()
    }

    private fun selectDestination(lat:Double,lon:Double,label:String) {
        val point=RoutingEngine.Point(lat,lon)
        if(!RoutingEngine.valid(point)){showError("Некорректная конечная точка");return}
        if(active)stopGuidance()
        ++searchRequest
        pickingOrigin=false
        pickingDestination=false
        followCar=false
        closeSearchForMap()
        destination=point
        goal?.remove()
        goal=map?.addMarker(MarkerOptions().position(LatLng(lat,lon)).title(label))
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat,lon),15f))
        invalidateRoutes()
        status.text=label.take(90)
        direction.text="Нажми «Маршрут», чтобы увидеть варианты Google"
        updateButtons()
    }
    private fun plan(){
        val to=destination?:run{showError("Сначала найди адрес или выбери точку");return}
        manualOrigin?.let{
            requestRouteFrom(it,to)
            return
        }
        val now=SystemClock.elapsedRealtime()
        val start=listOfNotNull(State.navFix,State.networkFix).firstOrNull{
            now-it.elapsedMs in 0L..15000L &&
                it.lat.isFinite() && it.lon.isFinite() &&
                !it.source.contains("Ручн")
        }?:State.approximateFix?.takeIf {
            ApproximateFixStore.usable(it,now)
        }?:run{
            showError("Определяю точку старта по GPS, Wi-Fi и сотовой сети...")
            startupProbe.start()
            return
        }
        if(start.source.startsWith("Примерно") || start.accuracy>250f){
            AlertDialog.Builder(this).setTitle("Старт приблизительный")
                .setMessage("Местоположение получено с погрешностью примерно ±"+
                    formatDistance(start.accuracy.toDouble())+
                    ". Начальная дорога может быть неверной. "+
                    "Построить маршрут от приблизительного центра?")
                .setNegativeButton("Подождать GPS",null)
                .setPositiveButton("Построить"){_,_->
                    requestRouteFrom(RoutingEngine.Point(start.lat,start.lon),to)
                }
                .show()
            return
        }
        requestRouteFrom(RoutingEngine.Point(start.lat,start.lon),to)
    }

    private fun requestRouteFrom(start:RoutingEngine.Point,to:RoutingEngine.Point){
        if(fetching)return
        if(RoutingEngine.meters(start,to)<35.0){
            showError("Точка старта слишком близка к цели")
            return
        }
        val request=++routeRequestId
        fetching=true
        routeButton.isEnabled=false
        status.text=if(trafficPrefs.trafficEnabled)
            "Google рассчитывает маршрут с учётом пробок..."
            else "Google рассчитывает варианты маршрута..."
        client.requestAlternatives(start,to){result->
            if(isFinishing || isDestroyed || request!=routeRequestId)
                return@requestAlternatives
            fetching=false
            routeButton.isEnabled=true
            result.fold(onSuccess={routes->
                if(routes.isEmpty()){showError("Google не вернул маршрутов");return@fold}
                candidates=routes.sortedBy{it.seconds.takeIf{sec->sec>0}?:Int.MAX_VALUE}
                chosen=0
                drawRoutes()
                showRouteOptions()
                orientRoutePreview(candidates[0])
                updateButtons()
                status.text="Выбери маршрут · "+routes.size+" вариант(ов)"
                saveRouteSession(false)
                direction.text="Выбери линию на карте или вариант ниже, затем «Поехали»"
            },onFailure={e->
                quotaSnapshot=null
                showError(if(e is RouteQuotaException)e.message?:"Лимит запросов"
                    else "Маршрут Google: "+(e.localizedMessage?:"нет ответа"))
            })
        }
    }
    private fun clearRoutes(){
        polylines.forEach{it.remove()}
        polylines.clear()
        remainingRoute=null
        remainingAlongMeters=0.0
        routesRow.visibility=View.GONE
        routeOptions.removeAllViews()
    }
    private fun drawRoutes(){
        polylines.forEach{it.remove()}
        polylines.clear()
        remainingRoute=null
        remainingAlongMeters=0.0
        val google=map?:return
        // Preview all alternatives, but only the chosen road during guidance.
        val shown=if(active)listOfNotNull(candidates.getOrNull(chosen)) else candidates
        for((idx,r) in shown.withIndex()){
            val primary=active || idx==chosen
            polylines.add(google.addPolyline(PolylineOptions()
                .addAll(r.points.map{LatLng(it.lat,it.lon)})
                .color(if(primary)blue else Color.rgb(151,157,164))
                .width(if(primary)dp(10).toFloat() else dp(6).toFloat())
                .zIndex(if(primary)2f else 1f)
                .clickable(!active)))
        }
    }
    /** Remove driven blue geometry; do not draw a grey trail. */
    private fun updateRemainingRoute(route:RoutingEngine.Route,fix:State.NavFix){
        if(!active || polylines.isEmpty())return
        if(remainingRoute!==route){
            remainingRoute=route
            remainingAlongMeters=0.0
        }
        // Draw from the shared ordered cursor, never globally re-project it.
        if(fix.source=="GPS" &&
            (tracker.match(fix)?.lateralMeters?:Double.POSITIVE_INFINITY)>60.0)return
        val along=tracker.progressMeters
        if(abs(along-remainingAlongMeters)<1.5)return
        remainingAlongMeters=along
        val forward=RouteDisplayGeometry.remaining(route.points,along)
        polylines[0].points=forward.map{LatLng(it.lat,it.lon)}
    }
    private fun showRouteOptions(){
        routeOptions.removeAllViews()
        routesRow.visibility=View.VISIBLE
        for((idx,r) in candidates.withIndex()){
            val selected=idx==chosen
            val minutes=(r.seconds/60).coerceAtLeast(1)
            val delay=r.staticSeconds?.let{((r.seconds-it)/60).coerceAtLeast(0)}?:0
            val title=(if(idx==0)"Быстрый" else "Вариант "+(idx+1))+
                " · "+String.format(Locale.getDefault(),"%.1f км",r.lengthKm)+
                " · "+minutes+" мин"+(if(r.trafficAware && delay>0)" (+$delay)" else "")
            val chip=button(title,if(selected)blue else glassButton,
                lightText){chooseRoute(idx)}
            val params=LinearLayout.LayoutParams(-2,dp(45)).apply{
                rightMargin=dp(7)
            }
            routeOptions.addView(chip,params)
        }
    }
    private fun chooseRoute(index:Int){
        if(active || index !in candidates.indices)return
        chosen=index
        drawRoutes()
        showRouteOptions()
        orientRoutePreview(candidates[index])
        status.text="Выбран маршрут "+(index+1)+" из "+candidates.size
        direction.text="Нажми «Поехали» для начала движения"
        updateButtons()
        saveRouteSession(false)
    }
    /** Planning mode: show all FYT alternatives from start to finish. */
    private fun orientRoutePreview(route:RoutingEngine.Route) {
        fitRoute(route)
    }

    private fun fitRoute(route:RoutingEngine.Route){
        val google=map?:return
        // Route selection must still show the WHOLE route, not a close-up.
        if(inspectingBuildings3d) {
            inspectingBuildings3d=false
            updateBuildings3dButton()
        }
        if(route.points.size<2)return
        val builder=LatLngBounds.Builder()
        val shown=if(fytRoutePreview)candidates else listOf(route)
        for(alternative in shown)
            for(p in alternative.points)builder.include(LatLng(p.lat,p.lon))
        val bounds=builder.build()
        val request=++routePreviewRequest
        // The explicit map dimensions make this safe even on a freshly
        // restored FYT screen whose GoogleMap layout is not ready yet.
        mapView.post {
            if(active || request!=routePreviewRequest ||
                candidates.getOrNull(chosen)!==route || map!==google)return@post
            val width=mapView.width
            val height=mapView.height
            if(width<=0 || height<=0)return@post
            // The right-hand padded viewport keeps all alternatives visible
            // even when switching the highlighted route. No change to driving.
            updateMapPadding()
            val update=if(fytRoutePreview)
                CameraUpdateFactory.newLatLngBounds(bounds,dp(24))
                else CameraUpdateFactory.newLatLngBounds(bounds,width,height,dp(48))
            google.animateCamera(update,750,null)
        }
    }

    private fun updateBuildings3dButton() {
        if(!::buildings3dButton.isInitialized)return
        buildings3dButton.text=if(buildings3dEnabled)"3D ✓" else "3D ✕"
        buildings3dButton.background=rounded(
            if(buildings3dEnabled)blue else glassButton,22)
        buildings3dButton.contentDescription=
            if(buildings3dEnabled)"3D-здания включены. Нажми для отключения."
            else "3D-здания выключены. Нажми для включения."
    }

    private fun navigationTilt(speedKmh:Double?):Float =
        if(inspectingBuildings3d && !active)
            max(NavigationCameraMath.tilt(speedKmh,BuildConfig.FYT7870_HEAD_UNIT),50f)
        else NavigationCameraMath.tilt(speedKmh,BuildConfig.FYT7870_HEAD_UNIT)

    /** Toggle actual 3D geometry, and use a tilted camera only in 3D preview. */
    private fun toggleBuildings3dPreview(){
        val google=map?:run{showError("Карта ещё загружается");return}
        buildings3dEnabled=!buildings3dEnabled
        buildings3dPrefs.edit().putBoolean("enabled",buildings3dEnabled).apply()
        // GoogleMap.isBuildingsEnabled controls the 3D buildings layer itself.
        google.isBuildingsEnabled=buildings3dEnabled
        inspectingBuildings3d=buildings3dEnabled && !active
        updateBuildings3dButton()
        if(active && BuildConfig.FYT7870_HEAD_UNIT){
            // During guidance the animation clock owns camera tilt, even
            // when the building layer is toggled. Avoid parallel animation.
            Toast.makeText(this,if(buildings3dEnabled)"3D-здания включены"
                else "3D-здания выключены",Toast.LENGTH_SHORT).show()
            return
        }
        if(buildings3dEnabled){
            val current=google.cameraPosition
            val camera=CameraPosition.Builder(current)
                .zoom(max(current.zoom,17.8f))
                .tilt(50f).build()
            google.animateCamera(CameraUpdateFactory.newCameraPosition(camera),
                800,null)
            Toast.makeText(this,"3D-здания включены",Toast.LENGTH_SHORT).show()
        }else{
            Toast.makeText(this,"3D-здания выключены",Toast.LENGTH_SHORT).show()
            if(active){
                followCar=true
                val camera=CameraPosition.Builder(google.cameraPosition)
                    .tilt(navigationTilt(latestSpeedKmh)).build()
                google.animateCamera(CameraUpdateFactory.newCameraPosition(camera),
                    700,null)
            }else{
                val route=candidates.getOrNull(chosen)
                if(route!=null)fitRoute(route)
                else{
                    val camera=CameraPosition.Builder(google.cameraPosition)
                        .tilt(0f).build()
                    google.animateCamera(CameraUpdateFactory.newCameraPosition(camera),
                        700,null)
                }
            }
        }
    }

    /** Driving mode: immediately focus ahead on the chosen route, even without GPS. */
    private fun focusGuidanceStart(route:RoutingEngine.Route){
        val google=map?:return
        if(route.points.size<2)return
        val now=SystemClock.elapsedRealtime()
        val current=if(manualOrigin!=null)null else
            listOfNotNull(latestDisplayed,State.navFix,State.networkFix)
                .firstOrNull {
                    now-it.elapsedMs in 0L..15000L &&
                        it.lat.isFinite() && it.lon.isFinite() &&
                        route.progress(RoutingEngine.Point(it.lat,it.lon)).lateralMeters<3000.0
                }
        val anchor=current?.let{RoutingEngine.Point(it.lat,it.lon)}
            ?:route.points.first()
        val progress=route.progressAt(tracker.progressMeters)
        val segment=progress.nearestShapeIndex.coerceIn(0,route.points.size-2)
        val heading=if(BuildConfig.FYT7870_HEAD_UNIT)
            DepartureHeading.routeBearing(route.points,tracker.progressMeters)
            else routeBearing(route.points[segment],route.points[segment+1])
        cameraHeading=heading
        if(BuildConfig.FYT7870_HEAD_UNIT){
            departureHeading.begin(heading,tracker.progressMeters)
            displayHeading=heading
            motionTargetBearing=heading.toFloat()
            motionTargetGyroYaw=State.gyroCumulativeYawDeg
            fytArrowTurn.reset();fytCameraTurn.reset()
            car?.rotation=heading.toFloat()
        }
        cameraZoom=NavigationCameraMath.zoom(latestSpeedKmh,progress.nextTurnMeters,BuildConfig.FYT7870_HEAD_UNIT)
        val ahead=NavigationCameraMath.routeLookAhead(route.points,segment,
            anchor,NavigationCameraMath.lookAheadMeters(latestSpeedKmh))
        val target=if(widescreen)anchor else ahead
        val camera=CameraPosition.Builder().target(LatLng(target.lat,target.lon))
            .bearing(heading.toFloat()).zoom(cameraZoom!!)
            .tilt(navigationTilt(latestSpeedKmh)).build()
        if(BuildConfig.FYT7870_HEAD_UNIT){
            // One owner of the camera: cancel the route preview animation.
            google.stopAnimation()
            cameraDesired=camera
            google.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
        }else google.animateCamera(CameraUpdateFactory.newCameraPosition(camera),750,null)
    }
    private fun updateFytNotices() {
        if(!widescreen || !active)return
        fytNoticeStatus?.text=status.text
        val guidanceNotice=FytNoticeText.direction(direction.text.toString())
        val hardwareNotice=FytNoticeText.hardware(hardwareStatus.text.toString(),
            fytCapabilities.summary,State.dr)
        fytNoticeDirection?.apply {
            text=guidanceNotice
            visibility=if(guidanceNotice.isBlank())View.GONE else View.VISIBLE
        }
        fytNoticeHardware?.apply {
            text=hardwareNotice
            visibility=if(hardwareNotice.isBlank())View.GONE else View.VISIBLE
        }
    }

    private fun updateButtons(){
        if(!::routeButton.isInitialized)return
        originButton.visibility=if(active)View.GONE else View.VISIBLE
        originButton.text=when{
            pickingOrigin -> "Отмена выбора"
            manualOrigin!=null -> "Старт: вручную"
            else -> "Точка старта"
        }
        originButton.background=rounded(if(pickingOrigin)blue else glassButton,22)
        (originButton.tag as? View)?.visibility=if(active)View.GONE else View.VISIBLE
        destinationButton.visibility=if(active)View.GONE else View.VISIBLE
        destinationButton.text=if(pickingDestination)"Укажи финиш" else "Точка финиша"
        destinationButton.background=rounded(if(pickingDestination)blue else glassButton,22)
        regularActions.visibility=if(active || destination==null)View.GONE else View.VISIBLE
        routeButton.visibility=if(active || destination==null)View.GONE else View.VISIBLE
        startButton.visibility=if(!active && candidates.isNotEmpty())View.VISIBLE else View.GONE
        stopButton.visibility=if(active)View.VISIBLE else View.GONE
        routesRow.visibility=if(!active && candidates.isNotEmpty())View.VISIBLE else View.GONE
        if(active){
            searchPopup?.dismiss()
            if(placesShowing){++searchRequest;clearPlaceResults()}
        }
        searchBar.visibility=if(active)View.GONE else View.VISIBLE
        maneuverCard.visibility=if(active)View.VISIBLE else View.GONE
        tripRow.visibility=if(active)View.VISIBLE else View.GONE
        if(widescreen){
            // Both guidance and route selection use a compact left column.
            status.visibility=if(active)View.GONE else View.VISIBLE
            direction.visibility=if(active)View.GONE else View.VISIBLE
            hardwareStatus.visibility=if(active)View.GONE else View.VISIBLE
            fytNoticeBanner?.visibility=if(active)View.VISIBLE else View.GONE
            fytGuidanceRow?.visibility=if(active)View.VISIBLE else View.GONE
            updateFytNotices()
            regularActions.visibility=if(active || destination==null)View.GONE else View.VISIBLE
            bottomPanel.setPadding(dp(14),dp(if(active)6 else 9),
                dp(14),dp(if(active)6 else 10))
            val column=fytLeftColumn
            val params=column?.layoutParams as? FrameLayout.LayoutParams
            if(params!=null){
                params.width=if(active || fytRoutePreview)fytGuidanceWidth() else fytPanelWidth()
                params.setMargins(dp(if(active)12 else 18),0,dp(12),dp(12))
                column.layoutParams=params
            }
            fytTopPanel?.let { panel ->
                val topParams=panel.layoutParams as FrameLayout.LayoutParams
                topParams.width=if(active || fytRoutePreview)fytGuidanceWidth() else fytPanelWidth()
                topParams.leftMargin=dp(if(active)12 else 18)
                panel.layoutParams=topParams
            }
            val badge=fytSpeedBadge
            val desiredParent=if(active)column else fytRightControls
            if(badge!=null && desiredParent!=null && badge.parent!==desiredParent){
                (badge.parent as? android.view.ViewGroup)?.removeView(badge)
                val badgeParams=LinearLayout.LayoutParams(dp(91),dp(86)).apply {
                    if(active)bottomMargin=dp(6) else topMargin=dp(11)
                    gravity=Gravity.LEFT
                }
                if(active)desiredParent.addView(badge,0,badgeParams)
                else desiredParent.addView(badge,badgeParams)
            }
            updateMapPadding()
        }
    }

    private fun saveRouteSession(inProgress:Boolean=active) {
        val chosenRoute=candidates.getOrNull(chosen)?:return
        State.currentGoogleRoute=chosenRoute
        session.save(chosenRoute,inProgress,tracker.progressMeters,
            latestDisplayed?:State.navFix)
    }

    private fun restoreRouteSession() {
        val snapshot=session.load()?:return
        restoredSnapshot=snapshot
        val current=State.currentGoogleRoute
        val persisted=snapshot.route
        val restoredRoute=if(current!=null &&
            current.points.size==persisted.points.size &&
            RoutingEngine.meters(current.destination,persisted.destination)<2.0 &&
            RoutingEngine.meters(current.points[current.points.size/2],
                persisted.points[persisted.points.size/2])<2.0)current
            else persisted
        candidates=listOf(restoredRoute)
        chosen=0
        destination=restoredRoute.destination
        val last=snapshot.pose?.let {
            State.NavFix(it.lat,it.lon,snapshot.bearing,120f,
                "Последняя сохранённая позиция",0L)
        }
        latestDisplayed=last
        tracker.bind(restoredRoute,last,snapshot.progressMeters)
        active=snapshot.active
        State.activeRouting=active
        State.currentGoogleRoute=restoredRoute
        State.gpsFilterRoutePoints=if(active)restoredRoute.points else emptyList()
        val first=restoredRoute.points.first()
        val restoredPoint=last?.let{RoutingEngine.Point(it.lat,it.lon)}?:first
        val segment=restoredRoute.progressAt(tracker.progressMeters).nearestShapeIndex
            .coerceIn(0,restoredRoute.points.size-2)
        val bearing=routeBearing(restoredRoute.points[segment],
            restoredRoute.points[segment+1])
        State.routeDrSeed=if(active) {
            val anchor=last?:State.NavFix(first.lat,first.lon,bearing,120f,
                "Старт сохранённого маршрута",SystemClock.elapsedRealtime())
            anchor.copy(elapsedMs=SystemClock.elapsedRealtime())
        }else null
        status.text=if(active)"Маршрут восстановлен · GPS/OBD подключаются"
            else "Сохранённый маршрут Google"
        direction.text=if(active)"После возвращения в приложение путь мог измениться. "+
            "Позиция проверяется заново."
            else "Нажми «Поехали» для продолжения"
    }

    private fun startGuidance(){
        val route=candidates.getOrNull(chosen)?:run{showError("Сначала выбери маршрут");return}
        active=true
        resetTrafficState()
        pickingOrigin=false
        pickingDestination=false
        arrivalSinceMs=0L
        ++routePreviewRequest
        drawRoutes() // Drop alternative lines when guidance begins.
        // Manual routing should not initialize OBD progress from a spoofed fix.
        tracker.bind(route,if(manualOrigin!=null)null else State.navFix)
        updateOriginMarker()
        followCar=true
        if(BuildConfig.FYT7870_HEAD_UNIT)cancelCarAnimation()
        departureHeading.reset()
        gpsCameraStability.reset()
        guidanceGpsTrusted=false
        cameraHeading=null
        cameraZoom=null
        displayHeading=null
        announcedKey=""
        offRouteSinceMs=0L
        speech?.stop()
        State.activeRouting=true
        State.gpsFilterRoutePoints=route.points
        val start=route.points.first()
        val bearing=routeBearing(route.points[0],route.points[1])
        State.routeDrSeed=State.NavFix(start.lat,start.lon,bearing,90f,
            "Старт маршрута",SystemClock.elapsedRealtime())
        if(!State.dr && !freshTrustedGps()){
            try{startForegroundService(Intent(this,NavService::class.java)
                .setAction(NavService.START_ROUTE_DR))}
            catch(e:Exception){showError("Датчики: "+(e.localizedMessage?:"ошибка"))}
        }
        status.text="Ведение по Google Maps включено"
        direction.text="GPS + сеть; при потере GPS — расчёт по OBD"
        updateButtons()
        saveRouteSession(true)
        focusGuidanceStart(route)
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }
    private fun stopGuidance(){
        // "Завершить" must cancel the entire plan, not simply pause guidance.
        active=false
        departureHeading.reset()
        gpsCameraStability.reset()
        guidanceGpsTrusted=false
        resetTrafficState()
        arrivalSinceMs=0L
        tracker.reset()
        State.activeRouting=false
        State.routeDrSeed=null
        speech?.stop()
        cancelCarAnimation()
        announcedKey=""
        cameraHeading=null
        cameraZoom=null
        displayHeading=null
        offRouteSinceMs=0L
        reroutePending=false
        ++routePreviewRequest
        invalidateRoutes() // Removes ALL alternatives and the saved route session.
        destination=null
        goal?.remove()
        goal=null
        pickingOrigin=false
        pickingDestination=false
        followCar=true
        initialPositionCentered=false
        initialPositionAccuracy=Float.POSITIVE_INFINITY
        // Keep a deliberately selected manual origin, but not an old route.
        updateOriginMarker()
        status.text="Навигация завершена · все маршруты удалены"
        direction.text="Выбери новую цель, чтобы построить маршрут."
        updateButtons()
    }
    private fun formatDistance(meters:Double):String =
        if(meters>=1000.0)String.format(Locale.getDefault(),"%.1f км",meters/1000.0)
        else meters.roundToInt().coerceAtLeast(0).toString()+" м"

    /** Stop the animation clock when leaving navigation or backgrounding. */
    private fun cancelCarAnimation(){
        carAnimator?.cancel()
        carAnimator=null
        motionTarget=null
        motionVisualAlong=null
        motionRoute=null
        motionRouteLengths=DoubleArray(0)
        motionRouteBends=emptyList()
        cameraDesired=null
        motionFrameMs=0L
        motionCameraMs=0L
        gpsDisplaySmoother.reset()
        fytArrowTurn.reset();fytCameraTurn.reset()
    }

    /**
     * Update a future display target; do NOT restart the animation clock.
     * Restarting a 200-ms animator at each 350-ms poll caused stop-go GPS.
     */
    private fun animateCarMarker(to:LatLng,heading:Float){
        val marker=car?:return
        val now=SystemClock.elapsedRealtime()
        if(!active){
            if(carAnimator!=null)cancelCarAnimation()
            marker.position=to
            marker.rotation=heading
            return
        }
        val r=candidates.getOrNull(chosen)
        val routeChanged=r!==motionRoute
        if(routeChanged){
            gpsDisplaySmoother.reset()
            motionRoute=r
            motionRouteLengths=if(r!=null)RouteTurnMatcher.cumulative(r.points)
                else DoubleArray(0)
            motionRouteBends=if(r!=null)
                RouteTurnMatcher.findBends(r.points,motionRouteLengths)
                else emptyList()
            motionVisualAlong=null
        }
        val projection=if(r!=null)
            RouteDisplayGeometry.projectNear(r.points,RoutingEngine.Point(
                to.latitude,to.longitude),tracker.progressMeters,25.0,25.0,
                heading.toDouble(),motionRouteLengths) else null
        motionTargetAlong=projection?.takeIf{it.lateralMeters<=13.0}?.alongMeters
        if(motionTargetAlong==null)motionVisualAlong=null
        if(motionVisualAlong==null && motionTargetAlong!=null && r!=null){
            val current=RouteDisplayGeometry.projectNear(r.points,RoutingEngine.Point(
                marker.position.latitude,marker.position.longitude),
                motionTargetAlong!!,35.0,25.0,null,motionRouteLengths)
            // Do not jump directly to the projected target when the marker
            // is off the road or has just changed route. Blend until near it.
            motionVisualAlong=if(BuildConfig.FYT7870_HEAD_UNIT)
                current?.takeIf{it.lateralMeters<=2.5}?.alongMeters
                else current?.takeIf{it.lateralMeters<=13.0}?.alongMeters?:motionTargetAlong
        }
        // The UI polls ~350 ms while GNSS may publish ~1 Hz. The same fix
        // must not restart dead-reckoned visual motion every poll: that
        // used to make the icon creep forward, then jump backward.
        val previousTarget=motionTarget
        val actualNewFix=routeChanged || previousTarget==null ||
            RoutingEngine.meters(
                RoutingEngine.Point(previousTarget.latitude,
                    previousTarget.longitude),
                RoutingEngine.Point(to.latitude,to.longitude))>0.75
        val headingChanged=abs(ContinuousMarkerMath.angleDelta(
            motionTargetBearing.toDouble(),heading.toDouble()))>3.0
        motionTarget=to
        motionTargetBearing=heading
        if(actualNewFix)motionTargetMs=now
        if(actualNewFix || headingChanged)
            motionTargetGyroYaw=State.gyroCumulativeYawDeg
        motionSpeedKmh=latestSpeedKmh?.takeIf{it.isFinite() && it in 2.0..160.0}
            ?:0.0
        val nav=State.navFix
        val freshGps=nav!=null && nav.source=="GPS" &&
            now-nav.elapsedMs in 0L..1700L &&
            nav.accuracy in 0f..45f && !State.dr &&
            (BuildConfig.FYT7870_HEAD_UNIT ||
                !AirAlerts.autoNavigationAlertActive())
        val freshObd=State.speedUpdatedElapsedMs>0L &&
            now-State.speedUpdatedElapsedMs in 0L..3000L
        motionForecastAllowed=motionSpeedKmh>2.0 &&
            (freshGps || (State.dr && freshObd))
        if(carAnimator==null){
            motionFrameMs=now
            motionCameraMs=now-SmoothCameraMath.FRAME_INTERVAL_MS
            carAnimator=ValueAnimator.ofFloat(0f,1f).apply{
                duration=1200L
                repeatCount=ValueAnimator.INFINITE
                interpolator=LinearInterpolator()
                addUpdateListener { drawCarMotionFrame() }
                start()
            }
        }
    }

    /** Draw frames continuously, with 0.48-s capped OBD/GPS extrapolation. */
    private fun drawCarMotionFrame(){
        val marker=car?:return
        val target=motionTarget?:return
        val now=SystemClock.elapsedRealtime()
        val dt=((now-motionFrameMs).coerceIn(0L,100L))/1000.0
        if(dt<0.008)return
        motionFrameMs=now
        // FYT already has a latency-compensated marker target. Limit
        // additional extrapolation to reduce forward/backward corrections.
        val ageSeconds=((now-motionTargetMs)/1000.0).coerceIn(0.0,
            if(BuildConfig.FYT7870_HEAD_UNIT)0.25 else 0.48)
        val extra=if(motionForecastAllowed)
            motionSpeedKmh/3.6*ageSeconds else 0.0
        val route=motionRoute
        val anchorAlong=motionTargetAlong
        var predictedAlong=if(route!=null && anchorAlong!=null)
            (anchorAlong+extra).coerceAtMost(motionRouteLengths.lastOrNull()
                ?:anchorAlong)
            else null
        if(predictedAlong!=null){
            // Don't visually enter a bend until the car really turns.
            val impending=motionRouteBends.firstOrNull{
                it.meters in anchorAlong!!..(predictedAlong+1.0) &&
                    abs(it.signedAngleDeg)>=35.0
            }
            if(impending!=null){
                val gyroRate=State.yawDegPerSec.takeIf{
                    State.gyroCalibrated &&
                        now-State.gyroSampleMs in 0L..850L && it.isFinite()
                }?:0.0
                val observed=motionTargetBearing.toDouble()
                val atVertex=impending.vertex
                val next=route!!.points.getOrNull(atVertex+1)
                val cur=route.points.getOrNull(atVertex)
                val outgoing=if(cur!=null && next!=null)
                    routeBearing(cur,next) else observed
                val headingReady=abs(ContinuousMarkerMath.angleDelta(
                    observed,outgoing))<=38.0
                val gyroReady=abs(gyroRate)>11.0 &&
                    sign(gyroRate)==sign(impending.signedAngleDeg)
                if(!headingReady && !gyroReady)
                    predictedAlong=min(predictedAlong,impending.meters-0.7)
            }
        }
        val desired=if(predictedAlong!=null && route!=null)
            RouteTurnMatcher.positionAt(route.points,motionRouteLengths,
                predictedAlong)
        else ContinuousMarkerMath.forward(
            RoutingEngine.Point(target.latitude,target.longitude),
            motionTargetBearing.toDouble(),motionSpeedKmh,
            if(motionForecastAllowed)ageSeconds else 0.0)
        val current=RoutingEngine.Point(marker.position.latitude,
            marker.position.longitude)
        val apart=RoutingEngine.meters(current,desired)
        val alpha=ContinuousMarkerMath.followFactor(dt,BuildConfig.FYT7870_HEAD_UNIT)
        val smoothGps=BuildConfig.FYT7870_HEAD_UNIT && guidanceGpsTrusted
        val blended=when{
            !apart.isFinite() || apart>230.0 -> {
                gpsDisplaySmoother.reset()
                desired
            }
            route!=null && predictedAlong!=null && motionVisualAlong!=null &&
                abs(predictedAlong-motionVisualAlong!!)<65.0 -> {
                val next=if(smoothGps)
                    gpsDisplaySmoother.along(motionVisualAlong!!,predictedAlong,
                        dt,latestSpeedKmh)
                    else motionVisualAlong!!+
                        (predictedAlong-motionVisualAlong!!)*alpha
                motionVisualAlong=next
                RouteTurnMatcher.positionAt(route.points,motionRouteLengths,next)
            }
            smoothGps -> gpsDisplaySmoother.point(current,desired,dt,latestSpeedKmh)
            else -> RoutingEngine.Point(
                current.lat+(desired.lat-current.lat)*alpha,
                current.lon+(desired.lon-current.lon)*alpha)
        }
        // Both the map and marker use this one continuous display pose.
        // Tiny steps are not accumulated into visible GPS camera jumps.
        if(RoutingEngine.meters(current,blended)>(if(smoothGps)0.02 else 0.035))
            marker.position=LatLng(blended.lat,blended.lon)
        if(apart>230.0)motionVisualAlong=predictedAlong
        else if(BuildConfig.FYT7870_HEAD_UNIT && route!=null && predictedAlong!=null &&
            motionVisualAlong!=null && abs(predictedAlong-motionVisualAlong!!)>=65.0)
            motionVisualAlong=null
        val deltaGyro=if(State.gyroCalibrated &&
            now-State.gyroSampleMs in 0L..850L &&
            (!BuildConfig.FYT7870_HEAD_UNIT || (motionSpeedKmh>2.5 &&
                abs(State.yawDegPerSec)>3.0)))
            (State.gyroCumulativeYawDeg-motionTargetGyroYaw)
                .coerceIn(if(BuildConfig.FYT7870_HEAD_UNIT)-10.0 else -20.0,
                    if(BuildConfig.FYT7870_HEAD_UNIT)10.0 else 20.0) else 0.0
        val heading=departureHeading.bearing ?: (motionTargetBearing.toDouble()+deltaGyro+360.0)%360.0
        // Smooth angular velocity per rendered frame, not one coarse
        // heading jump per location packet. Prevent compass zigzags.
        val newArrowAngle=if(BuildConfig.FYT7870_HEAD_UNIT)
            fytArrowTurn.step(marker.rotation.toDouble(),heading,dt,0.26,95.0,300.0)
            else SmoothCameraMath.bearing(marker.rotation.toDouble(),heading,dt,0.14,240.0)
        if(abs(ContinuousMarkerMath.angleDelta(
                marker.rotation.toDouble(),newArrowAngle))>0.04)
            marker.rotation=newArrowAngle.toFloat()

        // Keep the map on the frame clock as well. The former 70 ms
        // cadence (~14 FPS) made 3D map rotation visibly step on FYT.
        if(active && followCar && cameraDesired!=null &&
            now-motionCameraMs>=SmoothCameraMath.FRAME_INTERVAL_MS){
            val cameraDt=((now-motionCameraMs).coerceIn(1L,100L))/1000.0
            motionCameraMs=now
            val google=map
            val wanted=cameraDesired
            if(google!=null && wanted!=null){
                val currentCamera=google.cameraPosition
                val padding=drivingPadding
                val pinned=BuildConfig.FYT7870_HEAD_UNIT &&
                    widescreen && padding!=null && mapView.width>0 && mapView.height>0
                val gpsStable=BuildConfig.FYT7870_HEAD_UNIT && guidanceGpsTrusted
                val gpsMoving=if(gpsStable)gpsCameraStability.updateSpeed(latestSpeedKmh) else true
                val departure=departureHeading.bearing
                var anchorNeedsCorrection=false
                val center=if(pinned) {
                    // Follow the same filtered pose that was rendered above.
                    // No second deadband/position filter: it used to alternate
                    // between holding and catching up to a moving GPS marker.
                    anchorNeedsCorrection=true
                    RoutingEngine.Point(marker.position.latitude,marker.position.longitude)
                }else if(route!=null && predictedAlong!=null)
                    RouteTurnMatcher.positionAt(route.points,motionRouteLengths,
                        (if(BuildConfig.FYT7870_HEAD_UNIT)
                            motionVisualAlong?:predictedAlong else predictedAlong)+
                            NavigationCameraMath.lookAheadMeters(latestSpeedKmh))
                else RoutingEngine.Point(wanted.target.latitude,
                    wanted.target.longitude)
                val adjustedCenter=if(pinned)center else RoutingEngine.Point(
                    SmoothCameraMath.value(currentCamera.target.latitude,
                        center.lat,cameraDt,if(BuildConfig.FYT7870_HEAD_UNIT)0.32 else 0.18),
                    SmoothCameraMath.value(currentCamera.target.longitude,
                        center.lon,cameraDt,if(BuildConfig.FYT7870_HEAD_UNIT)0.32 else 0.18))
                // The car arrow integrates the latest gyro/GPS turn every
                // animation frame; rotating toward that angle eliminates
                // the second, coarse 350-ms heading stream.
                val cameraBearing=departure ?: if((latestSpeedKmh?:0.0)>=2.5 && gpsMoving)
                    marker.rotation.toDouble()
                    else currentCamera.bearing.toDouble()
                val newBearing=if(BuildConfig.FYT7870_HEAD_UNIT){
                    if(departure!=null){fytCameraTurn.reset();departure}
                    else if((latestSpeedKmh?:0.0)<2.5 || !gpsMoving){
                        fytCameraTurn.reset();currentCamera.bearing.toDouble()
                    }else if(gpsStable)fytCameraTurn.step(currentCamera.bearing.toDouble(),
                        cameraBearing,cameraDt,0.48,75.0,220.0)
                    else fytCameraTurn.step(currentCamera.bearing.toDouble(),cameraBearing,
                        cameraDt,0.34,75.0,220.0)
                }else SmoothCameraMath.bearing(currentCamera.bearing.toDouble(),cameraBearing,
                    cameraDt,0.18,205.0)
                val newZoom=if(gpsStable && !gpsMoving &&
                    abs(currentCamera.zoom-wanted.zoom)<0.025f)currentCamera.zoom
                    else SmoothCameraMath.value(
                        currentCamera.zoom.toDouble(),wanted.zoom.toDouble(),
                        cameraDt,if(gpsStable)0.75 else 0.36).toFloat()
                val newTilt=if(gpsStable && !gpsMoving &&
                    abs(currentCamera.tilt-wanted.tilt)<0.35f)currentCamera.tilt
                    else SmoothCameraMath.value(
                        currentCamera.tilt.toDouble(),wanted.tilt.toDouble(),
                        cameraDt,if(BuildConfig.FYT7870_HEAD_UNIT)1.1 else 0.44).toFloat()
                val camera=CameraPosition.Builder()
                    .target(LatLng(adjustedCenter.lat,adjustedCenter.lon))
                    .bearing(newBearing.toFloat())
                    .zoom(newZoom).tilt(newTilt).build()
                // Do not force map renderer work if pose is unchanged.
                val moved=RoutingEngine.meters(
                    RoutingEngine.Point(currentCamera.target.latitude,
                        currentCamera.target.longitude),adjustedCenter)
                if((anchorNeedsCorrection && moved>(if(gpsStable)0.02 else 0.01)) || SmoothCameraMath.hasVisibleChange(moved,
                    ContinuousMarkerMath.angleDelta(
                        currentCamera.bearing.toDouble(),newBearing),
                    newZoom-currentCamera.zoom.toDouble(),
                    newTilt-currentCamera.tilt.toDouble()))
                    google.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
            }
        }
    }

    /** Fixed blue circular badge with a white, heading-aligned arrow. */
    private fun arrowIcon():com.google.android.gms.maps.model.BitmapDescriptor {
        val size=dp(80)
        val bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.FILL}
        val cx=size/2f
        val radius=dp(36).toFloat()
        paint.color=Color.argb(85,0,0,0)
        canvas.drawCircle(cx,cx+dp(2),radius,paint)
        paint.color=Color.rgb(17,113,235)
        canvas.drawCircle(cx,cx,radius,paint)
        paint.color=Color.WHITE
        val arrow=Path().apply {
            moveTo(cx,cx-dp(25))
            lineTo(cx+dp(21),cx+dp(20))
            lineTo(cx,cx+dp(11))
            lineTo(cx-dp(21),cx+dp(20))
            close()
        }
        canvas.drawPath(arrow,paint)
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    /** Only close after a fresh, sustained endpoint observation. The DR
     * estimate must have fresh OBD data; cached/approximate positions alone
     * cannot finish a journey. Use actual along-route distance, including
     * the fractional final segment, instead of the coarse turn progress. */
    private fun shouldFinishRoute(route:RoutingEngine.Route,raw:State.NavFix?,
                                  projected:State.NavFix?,gnssTrusted:Boolean,
                                  obd:Double?,now:Long):Boolean {
        val remaining=tracker.remainingMeters
        val endpoint=route.points.lastOrNull()?:return false
        val near=if(gnssTrusted && raw!=null){
            val point=RoutingEngine.Point(raw.lat,raw.lon)
            remaining<=35.0 && RoutingEngine.meters(point,endpoint)<=40.0 &&
                RoutingEngine.meters(point,route.destination)<=60.0
        }else{
            projected!=null && obd!=null && remaining<=15.0 &&
                RoutingEngine.meters(RoutingEngine.Point(projected.lat,projected.lon),
                    endpoint)<=20.0
        }
        if(!near){arrivalSinceMs=0L;return false}
        if(arrivalSinceMs==0L)arrivalSinceMs=now
        return now-arrivalSinceMs>=if(gnssTrusted)1000L else 2000L
    }

    private fun finishAtDestination(estimated:Boolean){
        stopGuidance()
        val message=if(estimated)"Маршрут завершён · прибытие по расчёту OBD"
            else "Вы прибыли в пункт назначения"
        status.text=message
        Toast.makeText(this,message,Toast.LENGTH_LONG).show()
        speak(message)
    }

    private fun speak(text:String){
        if(voiceEnabled && speechReady && text.isNotBlank())
            speech?.speak(text,TextToSpeech.QUEUE_FLUSH,null,"google-route-voice")
    }

    private fun showTurnAndTrip(route:RoutingEngine.Route,
            progress:RoutingEngine.Progress,speedKmh:Double?,gpsTrusted:Boolean,
            now:Long){
        tripRow.visibility=View.VISIBLE
        val left=progress.remainingMeters.coerceAtLeast(0.0)
        remainingValue.text=formatDistance(left)
        val secondsLeft=trafficEta?.takeIf{
            route.trafficAware && trafficPrefs.trafficEnabled && now-it.updatedMs in 0L..900_000L
        }?.remaining(tracker.remainingMeters)?:progress.secondsRemaining
        val minutes=(secondsLeft/60).coerceAtLeast(0)
        etaValue.text=SimpleDateFormat("HH:mm",Locale.getDefault())
            .format(Date(System.currentTimeMillis()+secondsLeft.toLong()*1000L))
        speedValue.text=speedKmh?.roundToInt()?.toString()?:"—"
        val receiver=if(gpsTrusted && BuildConfig.FYT7870_HEAD_UNIT)
            (if(State.fytGpsActiveSource.contains("GM906BT"))"GM906BT"
                else "Внутренний GPS")
            else if(gpsTrusted)"GPS" else "Расчётная позиция OBD/DR"
        status.text=receiver+" · "+minutes+" мин до прибытия"+
            (if(route.trafficAware && trafficPrefs.trafficEnabled)" · с пробками" else "")
        val next=progress.nextTurn
        maneuverCard.visibility=View.VISIBLE
        if(next!=null){
            maneuverGlyph.text=when(next.type){
                1->"↰"
                2->"↱"
                3->"↑"
                4->"↶"
                5->"⟳"
                else->"↗"
            }
            maneuverTitle.text=next.instruction.ifBlank{"Следующий манёвр"}
            maneuverDistance.text="Через "+formatDistance(progress.nextTurnMeters)
            direction.text="Двигайся по выбранному маршруту Google"
            val band=when{
                progress.nextTurnMeters<=35.0->"now"
                progress.nextTurnMeters<=150.0->"150"
                progress.nextTurnMeters<=420.0->"420"
                else->""
            }
            val key=next.shapeIndex.toString()+":"+band
            if(band.isNotEmpty() && key!=announcedKey){
                announcedKey=key
                val speechText=when(band){
                    "now"->next.instruction
                    else->"Через "+progress.nextTurnMeters.roundToInt()+
                        " метров: "+next.instruction
                }
                speak(speechText)
            }
        }else{
            maneuverGlyph.text="↑"
            maneuverTitle.text="Следуй по маршруту"
            maneuverDistance.text=formatDistance(left)+" до цели"
            direction.text="Двигайся по выбранному маршруту Google"
        }
    }

    private fun moveGuidanceCamera(fix:State.NavFix,route:RoutingEngine.Route,
                    progress:RoutingEngine.Progress,speedKmh:Double?) {
        val m=map?:return
        val course=fix.bearing?.takeIf{it.isFinite()}
            ?:route.points.getOrNull(progress.nearestShapeIndex+1)?.let{
                routeBearing(route.points[progress.nearestShapeIndex],it)
            }
        // Camera bearing is smoothed through 0/360 degrees. Keep the last
        // heading at a standstill to avoid compass jitter rotating the map.
        cameraHeading=departureHeading.bearing ?: NavigationCameraMath.smoothBearing(cameraHeading,
            if((speedKmh?:0.0)>=3.0)course else null,43.0)
            ?:NavigationCameraMath.normalizeBearing(course?:0.0)
        val targetZoom=NavigationCameraMath.zoom(speedKmh,progress.nextTurnMeters,BuildConfig.FYT7870_HEAD_UNIT)
        cameraZoom=if(cameraZoom==null)targetZoom else
            (cameraZoom!!+(targetZoom-cameraZoom!!)*0.34f)
        val center=RouteDisplayGeometry.atDistance(route.points,
            tracker.progressMeters+NavigationCameraMath.lookAheadMeters(speedKmh))
        val camera=CameraPosition.Builder().target(LatLng(center.lat,center.lon))
            .bearing(cameraHeading!!.toFloat()).zoom(cameraZoom!!)
            .tilt(navigationTilt(speedKmh)).build()
        // Only set a target here. The map itself is moved by the permanent
        // per-frame animation clock; never launch a second Google camera
        // animation in parallel with it.
        cameraDesired=camera
    }

    private fun clearTrafficOffer(){
        trafficOffer=null
        if(::trafficOfferButton.isInitialized)trafficOfferButton.visibility=View.GONE
    }
    private fun resetTrafficState(){
        trafficEpoch++
        trafficCheckPending=false
        trafficLastCheck=SystemClock.elapsedRealtime()
        trafficEta=null
        clearTrafficOffer()
    }
    private fun offerStillUsable(offer:TrafficOffer,fix:State.NavFix?,now:Long):Boolean =
        mapForeground && active && trafficPrefs.trafficEnabled && !State.dr &&
            freshTrustedGps() && fix!=null && fix.source=="GPS" &&
            fix.accuracy<=30f && now-fix.elapsedMs in 0L..2500L &&
            now-offer.created in 0L..TrafficRoutingPolicy.OFFER_MAX_MS &&
            candidates.getOrNull(chosen)===offer.current &&
            RoutingEngine.meters(offer.origin,RoutingEngine.Point(fix.lat,fix.lon))<=80.0

    private fun acceptTrafficOffer(){
        val offer=trafficOffer?:return
        val fix=State.navFix
        if(!offerStillUsable(offer,fix,SystemClock.elapsedRealtime())){
            clearTrafficOffer()
            return
        }
        resetTrafficState()
        candidates=listOf(offer.route)
        chosen=0
        tracker.bind(offer.route,fix)
        State.gpsFilterRoutePoints=offer.route.points
        State.currentGoogleRoute=offer.route
        val first=offer.route.points.first()
        val bearing=routeBearing(first,offer.route.points[1])
        State.routeDrSeed=State.NavFix(first.lat,first.lon,bearing,90f,
            "Старт нового маршрута",SystemClock.elapsedRealtime())
        announcedKey=""
        offRouteSinceMs=0L
        arrivalSinceMs=0L
        drawRoutes()
        saveRouteSession(true)
        Toast.makeText(this,"Выбран более быстрый маршрут",Toast.LENGTH_SHORT).show()
    }

    private fun checkTraffic(route:RoutingEngine.Route,raw:State.NavFix?,
                             trustedGps:Boolean,now:Long){
        trafficOffer?.let{if(!offerStillUsable(it,raw,now))clearTrafficOffer()}
        if(!BuildConfig.FYT7870_HEAD_UNIT || !mapForeground || !active ||
            !trafficPrefs.trafficEnabled || !trustedGps || raw==null ||
            raw.accuracy>30f || State.dr || trafficCheckPending || reroutePending ||
            tracker.remainingMeters<500.0)return
        if(trafficLastCheck==0L){trafficLastCheck=now;return}
        if(now-trafficLastCheck<TrafficRoutingPolicy.CHECK_INTERVAL_MS)return
        if(automaticQuotaBlock()!=null){
            clearTrafficOffer()
            return
        }
        val local=tracker.match(raw)
        if(local==null || local.lateralMeters>35.0)return
        val to=destination?:return
        val origin=RoutingEngine.Point(raw.lat,raw.lon)
        val remaining=RouteDisplayGeometry.remaining(route.points,tracker.progressMeters)
        val meters=tracker.remainingMeters
        val oldEta=trafficEta?.takeIf{now-it.updatedMs in 0L..900_000L}?.remaining(meters)
            ?:route.progressAt(tracker.progressMeters).secondsRemaining
        val epoch=trafficEpoch
        trafficLastCheck=now
        trafficCheckPending=true
        client.requestAlternatives(origin,to,automatic=true){result->
            if(epoch!=trafficEpoch)return@requestAlternatives
            trafficCheckPending=false
            quotaSnapshot=null
            if(isFinishing || isDestroyed || !mapForeground || !active || State.dr ||
                !trafficPrefs.trafficEnabled || candidates.getOrNull(chosen)!==route ||
                reroutePending || !freshTrustedGps())return@requestAlternatives
            val latest=State.navFix?:return@requestAlternatives
            val at=SystemClock.elapsedRealtime()
            if(RoutingEngine.meters(origin,RoutingEngine.Point(latest.lat,latest.lon))>80.0)
                return@requestAlternatives
            val options=result.getOrNull()?.filter{it.trafficAware && it.seconds>0}
                ?.sortedBy{it.seconds}?:return@requestAlternatives
            if(options.isEmpty())return@requestAlternatives
            val matching=options.filter{TrafficRoutingPolicy.samePath(remaining,it.points)}
                .minByOrNull{it.seconds}
            if(matching!=null)trafficEta=TrafficRoutingPolicy.Eta(
                matching.seconds,meters,at)
            val best=options.first()
            if(TrafficRoutingPolicy.samePath(remaining,best.points))return@requestAlternatives
            // A matching returned path provides a live baseline. If Google
            // no longer offers the old road, compare with its last estimate.
            if(matching==null && !route.trafficAware)return@requestAlternatives
            val saving=TrafficRoutingPolicy.saving(matching?.seconds?:oldEta,best.seconds)
            if(saving==null)return@requestAlternatives
            val offer=TrafficOffer(best,route,origin,at,saving,matching==null)
            if(!offerStillUsable(offer,latest,at))return@requestAlternatives
            trafficOffer=offer
            trafficOfferButton.text=(if(offer.approximate)"~" else "")+
                (saving/60)+" мин быстрее · выбрать маршрут"
            trafficOfferButton.visibility=View.VISIBLE
        }
    }

    /** No rerouting from spoofed, network-only or DR-estimated positions. */
    private fun checkOffRoute(route:RoutingEngine.Route,raw:State.NavFix?,
                    trustedGps:Boolean,now:Long) {
        if(!active || !trustedGps || raw==null || State.dr){
            offRouteSinceMs=0L
            return
        }
        // Avoid false rerouting on a low-quality but still accepted fix.
        // A confirmed wrong turn should be visible after multiple samples.
        if(raw.accuracy>25f){offRouteSinceMs=0L;return}
        val lateral=tracker.match(raw)?.lateralMeters?:Double.POSITIVE_INFINITY
        if(lateral<max(65.0,raw.accuracy*2.0+25.0)){
            offRouteSinceMs=0L
            return
        }
        if(offRouteSinceMs==0L)offRouteSinceMs=now
        if(!reroutePending)
            direction.text="Возможный съезд с маршрута — проверяю GPS"
        if(now-offRouteSinceMs<8_000L || now-lastRerouteAt<120_000L ||
            reroutePending)return
        val quotaBlock=automaticQuotaBlock()
        if(quotaBlock!=null){
            direction.text=quotaBlock
            return
        }
        val to=destination?:return
        lastRerouteAt=now
        resetTrafficState()
        reroutePending=true
        direction.text="Отклонение от маршрута. Перестраиваю по GPS..."
        val origin=RoutingEngine.Point(raw.lat,raw.lon)
        client.requestAlternatives(origin,to,automatic=true){result->
            quotaSnapshot=null
            reroutePending=false
            if(isFinishing || isDestroyed || !active)return@requestAlternatives
            result.fold(onSuccess={options->
                if(options.isNotEmpty()){
                    resetTrafficState()
                    candidates=options.sortedBy{it.seconds.takeIf{sec->sec>0}?:Int.MAX_VALUE};chosen=0
                    tracker.bind(candidates[0],State.navFix)
                    saveRouteSession(true)
                    State.gpsFilterRoutePoints=candidates[0].points
                    drawRoutes()
                    offRouteSinceMs=0L
                    announcedKey=""
                    speak("Маршрут перестроен")
                }
            },onFailure={e->
                direction.text=if(e is RouteQuotaException)e.message?:"Лимит запросов"
                    else "Перестроение не удалось: "+(e.localizedMessage?:"сеть")
            })
        }
    }

    /**
     * Display-only snapping to a nearby Google route segment. A genuine
     * off-route GPS position remains unsnapped and can trigger a reroute.
     * Never feeds this position into Android GPS or spoofing checks.
     */
    private fun snapAcceptedGps(fix:State.NavFix,
                                route:RoutingEngine.Route):State.NavFix {
        val match=tracker.match(fix)?:return fix
        if(match.lateralMeters>35.0)return fix
        val idx=route.progressAt(tracker.progressMeters).nearestShapeIndex
            .coerceIn(0,route.points.lastIndex-1)
        val a=route.points[idx]
        val b=route.points[idx+1]
        val nearest=RouteDisplayGeometry.atDistance(route.points,tracker.progressMeters)
        val nearestLat=nearest.lat
        val nearestLon=nearest.lon
        val strength=(0.82-fix.accuracy/150.0).coerceIn(0.35,0.72)
        return fix.copy(
            lat=fix.lat+(nearestLat-fix.lat)*strength,
            lon=fix.lon+(nearestLon-fix.lon)*strength,
            // Prefer observed GPS course over the route tangent. Otherwise
            // the car arrow could rotate before the real intersection.
            bearing=fix.bearing?.takeIf{it.isFinite()} ?: routeBearing(a,b)
        )
    }

    /** Only used if Android killed the app process and cached maneuver
     * instructions are no longer in RAM. One authenticated online request
     * can refresh the selected route from a fresh genuine position.
     */
    private fun refreshRestoredTurns(fix:State.NavFix?,now:Long){
        val selected=candidates.getOrNull(chosen)?:return
        if(!active || selected.maneuvers.isNotEmpty() || savedRouteRefreshAttempted ||
            fix==null || now-fix.elapsedMs !in 0L..10000L ||
            fix.source!="GPS" || fix.accuracy>50f || State.dr ||
            (!BuildConfig.FYT7870_HEAD_UNIT &&
                AirAlerts.autoNavigationAlertActive()))return
        if(automaticQuotaBlock()!=null)return
        val dest=destination?:return
        savedRouteRefreshAttempted=true
        client.requestAlternatives(RoutingEngine.Point(fix.lat,fix.lon),dest,automatic=true){result->
            quotaSnapshot=null
            if(isFinishing || isDestroyed || !active)return@requestAlternatives
            result.getOrNull()?.firstOrNull()?.let{newRoute->
                resetTrafficState()
                candidates=listOf(newRoute)
                chosen=0
                tracker.bind(newRoute,State.navFix)
                State.gpsFilterRoutePoints=newRoute.points
                State.currentGoogleRoute=newRoute
                drawRoutes()
                saveRouteSession(true)
                direction.text="Маршрут Google и повороты восстановлены"
            }
        }
    }

    /**
     * Short, bounded display-only extrapolation for an accepted GPS sample.
     * No predicted coordinates are ever written back into the navigation state.
     */
    private fun responsiveMarkerFix(fix:State.NavFix,route:RoutingEngine.Route,
                                    now:Long,gpsTrusted:Boolean,
                                    observedHeading:Double?):State.NavFix {
        if(!gpsTrusted || fix.source!="GPS" || fix.accuracy>35f)return fix
        val speed=latestSpeedKmh?.takeIf{it.isFinite() && it in 5.0..135.0}
            ?:return fix
        val age=now-fix.elapsedMs
        if(age !in 0L..2500L)return fix
        // Time-based compensation, not a permanent 10m offset. 0.18 sec
        // covers display latency; do not project more than 1.15 sec/20m.
        val horizon=(age/1000.0+0.18).coerceAtMost(1.15)
        val advance=(speed/3.6*horizon).coerceIn(0.0,20.0)
        if(advance<0.7)return fix
        val yaw=State.yawDegPerSec.takeIf{
            State.gyroCalibrated &&
                now-State.gyroSampleMs in 0L..900L && it.isFinite()
        }
        val forecast=RouteDisplayGeometry.predictAhead(
            route.points,RoutingEngine.Point(fix.lat,fix.lon),
            observedHeading,advance,yaw,tracker.progressMeters)?:return fix
        return fix.copy(lat=forecast.lat,lon=forecast.lon)
    }

    private fun freshTrustedGps():Boolean{
        val f=State.navFix?:return false
        val now=SystemClock.elapsedRealtime()
        val obd=State.obdSpeedKmh()?.takeIf{now-State.speedUpdatedElapsedMs in 0L..3500L}
        val timeout=FytGpsFailover.timeoutMs(obd,BuildConfig.FYT7870_HEAD_UNIT)
        val gpsSpeed=State.gpsSpeedKmh?.takeIf{
            now-State.gpsSpeedUpdatedElapsedMs in 0L..timeout
        }
        return f.source=="GPS" && f.accuracy in 0f..(if(BuildConfig.FYT7870_HEAD_UNIT)50f else 30f) &&
            now-f.elapsedMs in 0L..timeout &&
            !FytGpsFailover.shouldUseObd(gpsSpeed,obd,now-f.elapsedMs,BuildConfig.FYT7870_HEAD_UNIT) &&
            (State.gpsSpeedKmh?:0.0)<=180.0 &&
            (BuildConfig.FYT7870_HEAD_UNIT ||
                !AirAlerts.autoNavigationAlertActive())
    }
    private fun centerOnCar(){
        if(placesShowing){++searchRequest;clearPlaceResults()}
        followCar=true
        val fix=manualPreviewFix()?:latestDisplayed?:State.navFix?:State.approximateFix
        val route=candidates.getOrNull(chosen)
        if(active && fix!=null && route!=null) {
            val progress=route.progressAt(tracker.progressMeters)
            moveGuidanceCamera(fix,route,progress,latestSpeedKmh)
            return
        }
        val p=fix?.let{LatLng(it.lat,it.lon)}
        if(p!=null)map?.animateCamera(CameraUpdateFactory.newLatLngZoom(
            p,if(fix.accuracy>120f)roughZoom(fix.accuracy) else 16f))
        else showError("Координаты пока не получены")
    }
    private val refresh=object:Runnable{
        override fun run(){
            val now=SystemClock.elapsedRealtime()
            val raw=State.navFix?.takeIf{
                now-it.elapsedMs in 0L..12000L &&
                    !it.source.contains("Ручн")
            }
            val approximate=State.approximateFix?.takeIf{
                ApproximateFixStore.usable(it,now)
            }
            val route=candidates.getOrNull(chosen)
            val obd=State.obdSpeedKmh()?.takeIf{
                State.speedUpdatedElapsedMs>0L &&
                now-State.speedUpdatedElapsedMs in 0L..3500L &&
                it.isFinite() && it in 0.0..180.0
            }
            if(::hardwareStatus.isInitialized && BuildConfig.FYT7870_HEAD_UNIT) {
                val speedFresh=State.speed!=null &&
                    now-State.speedUpdatedElapsedMs in 0L..3500L
                hardwareStatus.text=fytCapabilities.summary+" · OBD "+
                    (if(speedFresh)"✓" else "нет свежей скорости")+
                    (if(State.dr)" · "+State.gpsSpoofStatus else "")+
                    (if(BuildConfig.FYT_GOOGLE_KEY_FALLBACK)
                        " · Google API: проверь доступ FYT" else "")
            }
            val timeout=FytGpsFailover.timeoutMs(obd,BuildConfig.FYT7870_HEAD_UNIT)
            val gpsSpeed=State.gpsSpeedKmh?.takeIf {
                State.gpsSpeedUpdatedElapsedMs>0L &&
                now-State.gpsSpeedUpdatedElapsedMs in 0L..timeout &&
                it.isFinite() && it in 0.0..180.0
            }
            val fastFallback=FytGpsFailover.shouldUseObd(gpsSpeed,obd,
                raw?.takeIf{it.source=="GPS"}?.let{now-it.elapsedMs}?:Long.MAX_VALUE,BuildConfig.FYT7870_HEAD_UNIT)
            val gpsTrustedForSpeed=!fastFallback && raw!=null && raw.source=="GPS" &&
                !State.dr &&
                (BuildConfig.FYT7870_HEAD_UNIT ||
                    !AirAlerts.autoNavigationAlertActive()) &&
                raw.accuracy in 0f..(if(BuildConfig.FYT7870_HEAD_UNIT)50f else 30f) &&
                now-raw.elapsedMs in 0L..timeout && gpsSpeed!=null
            val selectedSpeed=NavigationSpeedSelector.choose(
                State.dr,gpsTrustedForSpeed,gpsSpeed,obd,BuildConfig.FYT7870_HEAD_UNIT)
            latestSpeedKmh=selectedSpeed.kmh
            displayedSpeedSource=selectedSpeed.source
            speedNumber.text=selectedSpeed.kmh?.roundToInt()?.toString()?:"—"
            speedSourceLabel.text=selectedSpeed.source
            speedSourceLabel.setTextColor(if(selectedSpeed.available)
                Color.rgb(140,204,255) else mutedText)
            speedBadgeBackground.setStroke(
                dp(if(selectedSpeed.source=="OBD")3 else 1),
                if(selectedSpeed.source=="OBD")
                    Color.rgb(255,65,67) else Color.argb(65,197,211,230))
            // When the driver picks a manual start, show it as the vehicle
            // position before guidance, regardless of stale GPS/network fixes.
            // On guidance start, the route odometer provides the position.
            var visible=if(active)raw else manualPreviewFix(now)?:raw?:approximate
            var markerVisible:State.NavFix?=visible
            var returningGps=false
            var estimated=visible?.source?.startsWith("Примерно")==true
            if(active && route!=null){
                refreshRestoredTurns(raw,now)
                val projected=tracker.update(now,obd,
                    raw?.takeUnless{fastFallback && it.source=="GPS"},State.networkFix,
                    State.yawDegPerSec,gpsSpeed.takeIf{gpsTrustedForSpeed})
                val gnssTrusted=!fastFallback && raw!=null && raw.source=="GPS" &&
                    !State.dr &&
                    (BuildConfig.FYT7870_HEAD_UNIT ||
                        !AirAlerts.autoNavigationAlertActive()) &&
                    raw.accuracy in 0f..50f &&
                    now-raw.elapsedMs in 0L..timeout &&
                    (gpsSpeed?:0.0)<=180.0 &&
                    // A manual route must not snap to a confident-looking
                    // spoofed fix far away from the selected road geometry.
                    (BuildConfig.FYT7870_HEAD_UNIT || manualOrigin==null || route.progress(
                        RoutingEngine.Point(raw.lat,raw.lon)).lateralMeters<=150.0)
                returningGps=BuildConfig.FYT7870_HEAD_UNIT && gnssTrusted &&
                    !guidanceGpsTrusted && motionTarget!=null
                if(gnssTrusted && raw!=null)tracker.alignWithValidatedGps(raw,gpsSpeed)
                if(BuildConfig.FYT7870_HEAD_UNIT){
                    if(guidanceGpsTrusted!=gnssTrusted){
                        gpsCameraStability.reset()
                        gpsDisplaySmoother.reset()
                    }
                    guidanceGpsTrusted=gnssTrusted
                    departureHeading.observe(latestSpeedKmh,tracker.progressMeters)
                }
                if(shouldFinishRoute(route,raw,projected,gnssTrusted,obd,now)){
                    latestDisplayed=if(gnssTrusted)raw else projected
                    latestDisplayed?.let{fix->
                        car?.position=LatLng(fix.lat,fix.lon)
                    }
                    finishAtDestination(!gnssTrusted)
                    handler.postDelayed(this,350L)
                    return
                }
                // NavService has already validated accepted GNSS samples.
                // Do not block real navigation when OBD is disconnected:
                // the inertial cursor cannot advance without live OBD.
                visible=if(gnssTrusted && raw!=null)
                    (if(returningGps)raw else snapAcceptedGps(raw,route)) else projected?:raw
                estimated=!gnssTrusted
                markerVisible=visible?.let{
                    if(returningGps)it else responsiveMarkerFix(it,route,now,gnssTrusted,
                        if(gnssTrusted)raw?.bearing else null)
                }
                if(visible!=null){
                    val progress=route.progressAt(tracker.progressMeters)
                    showTurnAndTrip(route,progress,latestSpeedKmh,gnssTrusted,now)
                    if(!gnssTrusted && tracker.turnStatus.startsWith("Притяжение"))
                        hardwareStatus.text=hardwareStatus.text.toString()+
                            " · "+tracker.turnStatus
                    markerVisible?.let { shown ->
                        updateRemainingRoute(route,shown)
                        // Camera must follow the very same display pose as
                        // the car icon, not an older unsmoothed GPS sample.
                        if(followCar)moveGuidanceCamera(shown,route,
                            route.progressAt(tracker.progressMeters),
                            latestSpeedKmh)
                    }
                }else{
                    status.text="Положение неизвестно: GPS и OBD недоступны"
                    direction.text="Проверь GPS, сеть и Bluetooth-адаптер"
                    maneuverCard.visibility=View.GONE
                }
                // Accepted GPS evidence can justify rerouting. Never trigger
                // this from DR, Wi-Fi alone or a spoofed GPS jump.
                checkOffRoute(route,raw,gnssTrusted,now)
                checkTraffic(route,raw,gnssTrusted,now)
                if(BuildConfig.FYT7870_HEAD_UNIT){
                    val q=currentQuota()
                    if(q.blockedReason(true)!=null){
                        clearTrafficOffer()
                        hardwareStatus.text=hardwareStatus.text.toString()+" · "+
                            (if(q.cloudBlockedUntil>q.now)"Google: квота ограничена до "+
                                RouteQuotaClock.display(q.cloudBlockedUntil)
                            else if(q.manualRemaining==0)"Лимит маршрутов исчерпан"
                            else "Автозапросы остановлены · ручных осталось ${q.manualRemaining}")
                    }
                }
            }
            latestDisplayed=visible
            updateAccuracyCircle(visible)
            if(!active && !pickingOrigin && !pickingDestination &&
                visible!=null && destination==null &&
                visible.source!="Ручная точка старта"){
                if(visible.source.startsWith("Примерно")){
                    status.text="Приблизительное положение · ±"+
                        formatDistance(visible.accuracy.toDouble())
                    direction.text="Круг — погрешность Android; жду более точный GPS"
                }else{
                    status.text="Положение найдено · "+
                        formatDistance(visible.accuracy.toDouble())+" точность"
                    direction.text=State.sourceDescription
                }
                maybeCenterStartupPosition(visible)
            }
            val shown=markerVisible
            if(shown!=null){
                val p=LatLng(shown.lat,shown.lon)
                val heading=shown.bearing?.takeIf{it.isFinite()}
                    ?:route?.points?.takeIf{it.size>1}?.let{
                        val idx=route.progressAt(tracker.progressMeters)
                            .nearestShapeIndex.coerceIn(0,it.size-2)
                        routeBearing(it[idx],it[idx+1])
                    }
                displayHeading=departureHeading.bearing ?: (if(BuildConfig.FYT7870_HEAD_UNIT && active)
                    SmoothCameraMath.stableHeading(displayHeading,
                        if((latestSpeedKmh?:0.0)>=2.5)heading else null)
                    else NavigationCameraMath.smoothBearing(displayHeading,
                        if((latestSpeedKmh?:0.0)>=2.0)heading else null,65.0))
                    ?:NavigationCameraMath.normalizeBearing(heading?:0.0)
                if(car==null){
                    car=map?.addMarker(MarkerOptions().position(p)
                        .icon(arrowIcon()).anchor(0.5f,0.5f).flat(true)
                        .alpha(1f)
                        .rotation(displayHeading!!.toFloat()).zIndex(12f)
                        .title("Автомобиль"))
                }else{
                    if(returningGps){
                        cancelCarAnimation()
                        car?.position=p
                    }
                    animateCarMarker(p,displayHeading!!.toFloat())
                }
                car?.title=when {
                    shown.source=="Ручная точка старта" ->
                        "Положение задано вручную · не GPS"
                    shown.source.startsWith("Примерно") ->
                        "Положение приблизительное (±"+
                            formatDistance(shown.accuracy.toDouble())+")"
                    estimated->"Расчётная позиция · GPS ненадёжен"
                    else->"Автомобиль · GPS/сеть"
                }
            }
            updateFytNotices()
            handler.postDelayed(this,if(active && BuildConfig.FYT7870_HEAD_UNIT)200L else 350L)
        }
    }
    override fun onResume(){
        super.onResume()
        mapForeground=true
        quotaSnapshot=null
        map?.isTrafficEnabled=BuildConfig.FYT7870_HEAD_UNIT && trafficPrefs.trafficEnabled
        if(!trafficPrefs.trafficEnabled)resetTrafficState()
        if(::mapView.isInitialized){
            mapView.onResume()
            handler.removeCallbacks(refresh);handler.post(refresh)
            if(hasLocationPermission()){
                startupProbe.start()
                startMonitoring()
            }
        }
    }
    override fun onPause(){
        mapForeground=false
        clearTrafficOffer()
        handler.removeCallbacks(refresh)
        cancelCarAnimation()
        startupProbe.stop()
        saveRouteSession()
        if(::mapView.isInitialized)mapView.onPause()
        super.onPause()
    }
    override fun onStart(){super.onStart();if(::mapView.isInitialized)mapView.onStart()}
    override fun onStop(){if(::mapView.isInitialized)mapView.onStop();super.onStop()}
    override fun onLowMemory(){super.onLowMemory();if(::mapView.isInitialized)mapView.onLowMemory()}
    override fun onSaveInstanceState(state:Bundle){
        super.onSaveInstanceState(state)
        if(::mapView.isInitialized)mapView.onSaveInstanceState(state)
    }
    override fun onDestroy(){
        handler.removeCallbacks(refresh)
        cancelCarAnimation()
        searchPopup?.dismiss()
        searchPopup=null
        searchRequest++
        geocodeWorker.shutdownNow()
        saveRouteSession()
        speech?.stop()
        speech?.shutdown()
        speech=null
        if(::mapView.isInitialized)mapView.onDestroy()
        super.onDestroy()
    }
    private fun routeBearing(a:RoutingEngine.Point,b:RoutingEngine.Point):Double =
        (Math.toDegrees(atan2((b.lon-a.lon)*cos(Math.toRadians(a.lat)),
            b.lat-a.lat))+360.0)%360.0
}

/** Pure display/route odometer. Never feeds its estimate into GPS authenticity checks. */
internal class RouteOdometer {
    private var route:RoutingEngine.Route?=null
    private var lengths=DoubleArray(0)
    private var distance=0.0
    private var lastTime=0L
    private var lastFixTime=0L
    private var lastAlignedGpsTime=0L
    private var yaw=0.0
    private var gyroYawTotalLast=Double.NaN
    private var yawLastActiveMs=0L
    private var bends=emptyList<RouteTurnMatcher.Bend>()
    private var correctionRemainingMeters=0.0
    private var lastTurnMatched=-1
    private var lastTurnMatchMs=0L
    var turnStatus="Гироскоп: ожидание"
        private set
    val progressMeters:Double get()=distance
    val remainingMeters:Double get()=( (lengths.lastOrNull()?:0.0)-distance).coerceAtLeast(0.0)
    fun reset(){
        route=null;lengths=DoubleArray(0);distance=0.0
        lastTime=0L;lastFixTime=0L;lastAlignedGpsTime=0L;yaw=0.0
        gyroYawTotalLast=Double.NaN
        yawLastActiveMs=0L;bends=emptyList()
        correctionRemainingMeters=0.0
        lastTurnMatched=-1;lastTurnMatchMs=0L
        turnStatus="Гироскоп: ожидание"
    }
    fun bind(r:RoutingEngine.Route,initial:State.NavFix?,
             restoredProgressMeters:Double?=null){
        reset();route=r
        lengths=DoubleArray(r.points.size)
        for(i in 1 until r.points.size)lengths[i]=lengths[i-1]+
            RoutingEngine.meters(r.points[i-1],r.points[i])
        bends=RouteTurnMatcher.findBends(r.points,lengths)
        gyroYawTotalLast=State.gyroCumulativeYawDeg
        distance=(restoredProgressMeters?.takeIf{it.isFinite()}
            ?:initial?.let{project(it.lat,it.lon)?.first}
            ?:0.0).coerceIn(0.0,lengths.last())
        lastTime=SystemClock.elapsedRealtime()
    }
    /** Keep the inertial cursor synchronized to accepted, fresh GPS while
     * satellite navigation is working. Otherwise an OBD-less journey would
     * leave the DR fallback cursor far behind the actual car position.
     */
    fun match(fix:State.NavFix,heading:Double?=null):RouteDisplayGeometry.Projection? {
        val r=route?:return null
        return RouteDisplayGeometry.projectNear(r.points,
            RoutingEngine.Point(fix.lat,fix.lon),distance,35.0,35.0,heading,lengths)
    }

    fun alignWithValidatedGps(fix:State.NavFix,gpsKmh:Double?=null) {
        if(fix.source!="GPS" || fix.accuracy !in 0f..50f ||
            fix.elapsedMs<=lastAlignedGpsTime)return
        lastAlignedGpsTime=fix.elapsedMs
        val match=match(fix,fix.bearing.takeIf{(gpsKmh?:0.0)>=5.0})?:return
        if(match.lateralMeters>max(40.0,fix.accuracy*1.6))return
        // One GPS sample can correct a small error, not skip a ramp or loop.
        // The cursor has already integrated OBD up to lastTime. Compare
        // against a GPS projection at that same instant, never add the gap twice.
        val lag=if(BuildConfig.FYT7870_HEAD_UNIT && lastTime-fix.elapsedMs in 0L..1200L)
            State.fytMotion.advance(fix.elapsedMs,lastTime) else 0.0
        distance=(distance+(match.alongMeters+lag-distance).coerceIn(-15.0,15.0))
            .coerceIn(0.0,lengths.lastOrNull()?:0.0)
        correctionRemainingMeters=0.0
        yaw=0.0
        gyroYawTotalLast=State.gyroCumulativeYawDeg
        lastFixTime=max(lastFixTime,fix.elapsedMs)
    }

    fun update(now:Long,obd:Double?,fix:State.NavFix?,
               network:State.NavFix?,yawDegreesPerSecond:Double,
               gpsKmh:Double?=null):State.NavFix? {
        val r=route?:return null
        if(lengths.size<2)return null
        val dt=((now-lastTime)/1000.0).coerceIn(0.0,2.0)
        lastTime=now
        val motionSpeed=obd?:gpsKmh
        if(motionSpeed!=null)distance=(distance+motionSpeed/3.6*dt).coerceAtMost(lengths.last())
        val calibrated=State.gyroCalibrated &&
            now-State.gyroSampleMs in 0L..850L
        val yawTotal=State.gyroCumulativeYawDeg
        val stepYaw=if(gyroYawTotalLast.isFinite() && yawTotal.isFinite())
            (yawTotal-gyroYawTotalLast).coerceIn(-65.0,65.0) else 0.0
        gyroYawTotalLast=yawTotal
        val rate=if(calibrated && yawDegreesPerSecond.isFinite())
            yawDegreesPerSecond else 0.0
        if(obd!=null && obd>4.0 && calibrated && abs(rate)>=5.0) {
            // Capture all physical gyro samples since the last UI refresh;
            // polling only the instantaneous rate missed short turns.
            yaw=(yaw+stepYaw).coerceIn(-160.0,160.0)
            yawLastActiveMs=now
        }else if(now-yawLastActiveMs>700L) {
            yaw*=0.62
            if(abs(yaw)<3.0)yaw=0.0
        }
        turnStatus=when {
            !State.sensorGyroAvailable -> "гироскоп недоступен"
            !State.gyroCalibrated -> "гироскоп ✕ калибровка"
            !calibrated -> "гироскоп: нет свежих данных"
            obd==null -> "гироскоп ✓, OBD нет скорости"
            else -> "гироскоп "+(if(rate>5.0)"↪" else if(rate < -5.0)"↩" else "↑")+
                " "+String.format(java.util.Locale.US,"%.0f°/с",rate)
        }
        // Match an ACTUAL bend in the route geometry, independent of Google
        // maneuver indexes. The OBD odometer may be off by 50-100 meters.
        if(abs(yaw)>=12.0 && abs(rate)>=6.0 && calibrated &&
            obd!=null && obd>4.0 && now-lastTurnMatchMs>=2500L) {
            val match=RouteTurnMatcher.choose(bends,distance,yaw,lastTurnMatched)
            if(match!=null){
                // Choose the closest matching bend on EITHER side of the
                // OBD estimate. Keep correction signed: negative means the
                // physically detected bend was BEHIND the estimated marker.
                correctionRemainingMeters=(match.meters-distance)
                    .coerceIn(-125.0,125.0)
                lastTurnMatched=match.vertex
                lastTurnMatchMs=now
                turnStatus=(if(match.signedAngleDeg>0)"↪" else "↩")+
                    " поворот "+(if(correctionRemainingMeters<0)"позади" else "впереди")+
                    " · "+String.format(java.util.Locale.US,"%+.0f м",
                        correctionRemainingMeters)
                yaw=0.0
            }
        }
        if(abs(correctionRemainingMeters)>0.25) {
            val correction=RouteTurnMatcher.correctionStep(
                correctionRemainingMeters,dt)
            // Avoid visibly driving backward when correction is negative.
            val forward=(obd?:0.0)/3.6*dt
            val step=max(correction,-forward-0.5)
            distance=(distance+step).coerceIn(0.0,lengths.last())
            correctionRemainingMeters-=step
            if(abs(correctionRemainingMeters)<0.3)correctionRemainingMeters=0.0
            turnStatus="Притяжение к повороту "+
                (if(correctionRemainingMeters<0)"назад" else "вперёд")+
                " · осталось "+String.format(java.util.Locale.US,"%.0f м",
                    abs(correctionRemainingMeters))
        }
        // Use the most recent *independently validated* GPS samples,
        // including during OBD dead reckoning. The DR position must NOT
        // feed back into itself as independent evidence.
        for(candidate in listOfNotNull(State.recentTrustedGps,network,fix)){
            if(candidate.elapsedMs<=lastFixTime ||
                now-candidate.elapsedMs !in 0L..15000L ||
                candidate.accuracy !in 1f..150f)continue
            if(candidate.source!="GPS" && candidate.source!="Wi-Fi/сеть")continue
            if(candidate.source=="GPS" && candidate.accuracy>50f)continue
            if(BuildConfig.FYT7870_HEAD_UNIT && candidate.source=="GPS" &&
                (State.dr || now-candidate.elapsedMs>FytGpsFailover.timeoutMs(obd,true)))continue
            val matched=project(candidate.lat,candidate.lon)?:continue
            val along=matched.first
            val lateral=matched.second
            if(lateral>max(70.0,candidate.accuracy*1.8))continue
            if(abs(along-distance)>max(90.0,candidate.accuracy*2.5))continue
            val confidence=if(candidate.source=="GPS")
                if(candidate.accuracy<=25f)0.12 else 0.06
                else 0.035
            distance=(distance+(along-distance).coerceIn(-20.0,20.0)*confidence)
                .coerceIn(0.0,lengths.last())
            lastFixTime=candidate.elapsedMs
        }
        val d=distance.coerceIn(0.0,lengths.last())
        var i=0
        while(i<lengths.lastIndex-1 && lengths[i+1]<d)i++
        val segment=(lengths[i+1]-lengths[i]).coerceAtLeast(0.001)
        val fraction=((d-lengths[i])/segment).coerceIn(0.0,1.0)
        val a=r.points[i];val b=r.points[i+1]
        return State.NavFix(a.lat+(b.lat-a.lat)*fraction,
            a.lon+(b.lon-a.lon)*fraction,bearing(a,b),100f,
            "OBD · расчёт по маршруту",now)
    }
    private fun project(lat:Double,lon:Double):Pair<Double,Double>? {
        val r=route?:return null
        val p=RouteDisplayGeometry.projectNear(r.points,
            RoutingEngine.Point(lat,lon),distance,90.0,90.0,null,lengths)?:return null
        return p.alongMeters to p.lateralMeters
    }
    private fun bearing(a:RoutingEngine.Point,b:RoutingEngine.Point):Double =
        (Math.toDegrees(atan2((b.lon-a.lon)*cos(Math.toRadians(a.lat)),
            b.lat-a.lat))+360.0)%360.0
}
