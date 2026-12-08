package com.atelier.manager

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class Order(
    val id: Long,
    val customer: String,
    val phone: String,
    val item: String,
    val model: String,
    val measurements: String,
    val received: String,
    val fitting: String,
    val fittingNotes: String,
    val due: String,
    val price: Double,
    val deposit: Double,
    val status: String,
    val notes: String,
    val imagePath: String,
    val fittingImagePath: String,
    val extraImagePaths: List<String>
) {
    val remaining: Double get() = price - deposit
    val isClosed: Boolean get() = status == "تم التسليم" || status == "ملغي"
    val hasNoDeposit: Boolean get() = !isClosed && price > 0.0 && deposit <= 0.0
    val hasRemainingBalance: Boolean get() = !isClosed && remaining > 0.0
    val allImages: List<String>
        get() = (listOf(imagePath, fittingImagePath) + extraImagePaths)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
}

class AtelierDb(context: Context) : SQLiteOpenHelper(context, "atelier.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE orders(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                customer TEXT NOT NULL,
                phone TEXT,
                item TEXT,
                model TEXT,
                measurements TEXT,
                received TEXT,
                fitting TEXT,
                fitting_notes TEXT,
                due TEXT NOT NULL,
                price REAL DEFAULT 0,
                deposit REAL DEFAULT 0,
                status TEXT DEFAULT 'طلب جديد',
                notes TEXT,
                image_path TEXT,
                fitting_image_path TEXT,
                extra_images TEXT
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE orders ADD COLUMN image_path TEXT")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE orders ADD COLUMN fitting_image_path TEXT")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE orders ADD COLUMN fitting_notes TEXT")
            db.execSQL("ALTER TABLE orders ADD COLUMN extra_images TEXT")
        }
    }

    fun add(values: ContentValues): Long = writableDatabase.insert("orders", null, values)

    fun update(id: Long, values: ContentValues) {
        writableDatabase.update("orders", values, "id=?", arrayOf(id.toString()))
    }

    fun delete(id: Long) {
        writableDatabase.delete("orders", "id=?", arrayOf(id.toString()))
    }

    fun all(): List<Order> {
        val list = mutableListOf<Order>()
        readableDatabase.rawQuery("SELECT * FROM orders ORDER BY due ASC", null).use { c ->
            val hasFittingNotes = c.columnIndex("fitting_notes") >= 0
            val hasExtraImages = c.columnIndex("extra_images") >= 0
            while (c.moveToNext()) {
                val extraRaw = if (hasExtraImages) (c.getString(c.columnIndexOrThrow("extra_images")) ?: "") else ""
                val extraList = extraRaw.split("|").map { it.trim() }.filter { it.isNotBlank() }
                list.add(
                    Order(
                        id = c.getLong(c.columnIndexOrThrow("id")),
                        customer = c.getString(c.columnIndexOrThrow("customer")) ?: "",
                        phone = c.getString(c.columnIndexOrThrow("phone")) ?: "",
                        item = c.getString(c.columnIndexOrThrow("item")) ?: "",
                        model = c.getString(c.columnIndexOrThrow("model")) ?: "",
                        measurements = c.getString(c.columnIndexOrThrow("measurements")) ?: "",
                        received = c.getString(c.columnIndexOrThrow("received")) ?: "",
                        fitting = c.getString(c.columnIndexOrThrow("fitting")) ?: "",
                        fittingNotes = if (hasFittingNotes) (c.getString(c.columnIndexOrThrow("fitting_notes")) ?: "") else "",
                        due = c.getString(c.columnIndexOrThrow("due")) ?: "",
                        price = c.getDouble(c.columnIndexOrThrow("price")),
                        deposit = c.getDouble(c.columnIndexOrThrow("deposit")),
                        status = c.getString(c.columnIndexOrThrow("status")) ?: "طلب جديد",
                        notes = c.getString(c.columnIndexOrThrow("notes")) ?: "",
                        imagePath = c.getString(c.columnIndexOrThrow("image_path")) ?: "",
                        fittingImagePath = c.getString(c.columnIndexOrThrow("fitting_image_path")) ?: "",
                        extraImagePaths = extraList
                    )
                )
            }
        }
        return list
    }
}

class ReminderScheduler(private val context: Context) {
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    private val dueReminderDays = listOf(5, 3, 1, 0)
    private val fittingReminderDays = listOf(1, 0)

    fun cancel(orderId: Long) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (days in dueReminderDays) {
            val requestCode = (orderId * 100 + days).toInt()
            val intent = Intent(context, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pi)
            pi.cancel()
        }
        for (days in fittingReminderDays) {
            val requestCode = (orderId * 100 + 20 + days).toInt()
            val intent = Intent(context, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pi)
            pi.cancel()
        }
    }

    fun schedule(
        orderId: Long,
        customer: String,
        item: String,
        due: String,
        fitting: String,
        status: String
    ) {
        if (status == "تم التسليم" || status == "ملغي") {
            cancel(orderId)
            return
        }
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        scheduleForDate(
            alarm = alarm,
            orderId = orderId,
            dateStr = due,
            daysList = dueReminderDays,
            codeOffset = 0,
            buildTitle = { d -> if (d == 0) "موعد التسليم النهارده" else "تذكير تسليم: باقي $d أيام" },
            buildMessage = { d ->
                val suffix = if (d == 0) "اليوم" else "في $due"
                "$customer — $item — التسليم $suffix"
            }
        )

        if (fitting.isNotBlank()) {
            scheduleForDate(
                alarm = alarm,
                orderId = orderId,
                dateStr = fitting,
                daysList = fittingReminderDays,
                codeOffset = 20,
                buildTitle = { d -> if (d == 0) "موعد البروفة النهارده" else "تذكير بروفة: غدًا" },
                buildMessage = { d ->
                    val suffix = if (d == 0) "اليوم" else "بتاريخ $fitting"
                    "$customer — $item — البروفة $suffix"
                }
            )
        }
    }

    private fun scheduleForDate(
        alarm: AlarmManager,
        orderId: Long,
        dateStr: String,
        daysList: List<Int>,
        codeOffset: Int,
        buildTitle: (Int) -> String,
        buildMessage: (Int) -> String
    ) {
        try {
            val parsed = dateFmt.parse(dateStr) ?: return
            val cal = Calendar.getInstance()
            for (days in daysList) {
                cal.time = parsed
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.add(Calendar.DAY_OF_MONTH, -days)
                if (cal.timeInMillis <= System.currentTimeMillis()) continue

                val requestCode = (orderId * 100 + codeOffset + days).toInt()
                val intent = Intent(context, ReminderReceiver::class.java).apply {
                    putExtra("title", buildTitle(days))
                    putExtra("message", buildMessage(days))
                    putExtra("notificationId", requestCode)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                } else {
                    alarm.set(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                }
            }
        } catch (_: Exception) {
        }
    }
}

class BackupManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("atelier_backup_prefs", Context.MODE_PRIVATE)
    private val stampFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun lastBackupLabel(): String {
        val millis = prefs.getLong("last_backup_millis", 0L)
        if (millis <= 0L) return "لم يتم إنشاء نسخة احتياطية بعد"
        return "آخر نسخة احتياطية: ${stampFmt.format(Date(millis))}"
    }

    fun hasRecordedBackup(): Boolean = prefs.getLong("last_backup_millis", 0L) > 0L

    fun storedImagesCount(): Int {
        val dir = File(context.filesDir, "model_images")
        if (!dir.exists()) return 0
        return dir.walkTopDown().filter { it.isFile }.count()
    }

    fun exportZip(uri: Uri, db: AtelierDb) {
        val dbFile = context.getDatabasePath("atelier.db")
        val imagesDir = File(context.filesDir, "model_images")
        db.close()
        try {
            context.contentResolver.openOutputStream(uri)?.use { raw ->
                ZipOutputStream(raw).use { zip ->
                    if (dbFile.exists()) {
                        zip.putNextEntry(java.util.zip.ZipEntry("atelier.db"))
                        dbFile.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    if (imagesDir.exists()) {
                        imagesDir.walkTopDown().filter { it.isFile }.forEach { file ->
                            val relative = file.relativeTo(imagesDir).invariantSeparatorsPath
                            zip.putNextEntry(java.util.zip.ZipEntry("model_images/$relative"))
                            file.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
            }
            prefs.edit().putLong("last_backup_millis", System.currentTimeMillis()).apply()
        } finally {
            db.writableDatabase
        }
    }

    fun importZip(uri: Uri, db: AtelierDb) {
        val dbFile = context.getDatabasePath("atelier.db")
        val imagesDir = File(context.filesDir, "model_images")
        val restoreDir = File(context.cacheDir, "atelier_restore").apply {
            deleteRecursively()
            mkdirs()
        }
        db.close()
        try {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name.replace("\\", "/")
                        val allowed = name == "atelier.db" || name.startsWith("model_images/")
                        if (allowed && !name.contains("../") && !name.startsWith("/")) {
                            val out = File(restoreDir, name)
                            out.parentFile?.mkdirs()
                            if (!entry.isDirectory) {
                                out.outputStream().use { zip.copyTo(it) }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            val restoredDb = File(restoreDir, "atelier.db")
            require(restoredDb.exists() && restoredDb.length() > 0L) { "ملف النسخة الاحتياطية غير صالح أو فارغ" }
            restoredDb.copyTo(dbFile, overwrite = true)

            imagesDir.deleteRecursively()
            val restoredImages = File(restoreDir, "model_images")
            if (restoredImages.exists()) {
                restoredImages.copyRecursively(imagesDir, overwrite = true)
            }
        } finally {
            restoreDir.deleteRecursively()
            db.writableDatabase
        }
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var db: AtelierDb
    private lateinit var reminders: ReminderScheduler
    private lateinit var backup: BackupManager
    private lateinit var root: LinearLayout
    private lateinit var backPressedCallback: OnBackPressedCallback

    private val beige = 0xFFF7F3F0.toInt()
    private val mauve = 0xFF8D656B.toInt()
    private val dark = 0xFF352D2F.toInt()
    private val muted = 0xFF817579.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    private var selectedImagePath: String = ""
    private var selectedFittingImagePath: String = ""
    private var extraImagesList: MutableList<String> = mutableListOf()
    private var imagePreview: ImageView? = null
    private var fittingImagePreview: ImageView? = null
    private var extraImagesContainer: LinearLayout? = null
    private var hasUnsavedFormChanges: Boolean = false
    private var lastSearchQuery: String = ""
    private val screenHistory = ArrayDeque<View>()

    private val isWideScreen: Boolean
        get() = resources.configuration.smallestScreenWidthDp >= 600

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun contentHorizontalPadding(): Int {
        val screenWidthPx = resources.displayMetrics.widthPixels
        val maxContentWidthPx = dp(680)
        return if (isWideScreen && screenWidthPx > maxContentWidthPx) {
            ((screenWidthPx - maxContentWidthPx) / 2).coerceAtLeast(dp(24))
        } else {
            dp(16)
        }
    }

    private fun rounded(color: Int, radius: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun addGap(height: Int = 12) {
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun savePickedImage(uri: Uri, prefix: String): String {
        val folder = File(filesDir, "model_images").apply { if (!exists()) mkdirs() }
        val destination = File(folder, "${prefix}_${System.currentTimeMillis()}_${(100..999).random()}.jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        return destination.absolutePath
    }

    private val modelImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                selectedImagePath = savePickedImage(uri, "model")
                hasUnsavedFormChanges = true
                showImagePreview(imagePreview, selectedImagePath)
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر حفظ صورة الموديل: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val fittingImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                selectedFittingImagePath = savePickedImage(uri, "fitting")
                hasUnsavedFormChanges = true
                showImagePreview(fittingImagePreview, selectedFittingImagePath)
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر حفظ صورة البروفة: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val extraImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val saved = savePickedImage(uri, "detail")
                extraImagesList.add(saved)
                hasUnsavedFormChanges = true
                renderExtraImagesEditor()
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر حفظ الصورة الإضافية: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            try {
                backup.exportZip(uri, db)
                Toast.makeText(this, "تم إنشاء نسخة احتياطية تشمل البيانات والصور", Toast.LENGTH_LONG).show()
                screenHistory.clear()
                showBackupSettings()
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر إنشاء النسخة الاحتياطية: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                backup.importZip(uri, db)
                db.all().forEach {
                    reminders.cancel(it.id)
                    reminders.schedule(it.id, it.customer, it.item, it.due, it.fitting, it.status)
                }
                Toast.makeText(this, "تمت استعادة البيانات وتحديث التذكيرات", Toast.LENGTH_LONG).show()
                hasUnsavedFormChanges = false
                lastSearchQuery = ""
                screenHistory.clear()
                showDashboard()
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر استعادة النسخة: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = AtelierDb(this)
        reminders = ReminderScheduler(this)
        backup = BackupManager(this)
        window.statusBarColor = beige
        window.navigationBarColor = beige

        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        }
        onBackPressedDispatcher.addCallback(this, backPressedCallback)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 55)
        }
        showDashboard()
    }

    private fun base(title: String) {
        val content = findViewById<ViewGroup>(android.R.id.content)
        if (content.childCount > 0) {
            content.getChildAt(0)?.let { screenHistory.addLast(it) }
        }

        val hPad = contentHorizontalPadding()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dp(18), hPad, dp(28))
            setBackgroundColor(beige)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(beige)
        }
        scroll.addView(root)
        setContentView(scroll)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(white, 20)
            elevation = dp(2).toFloat()
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val heading = TextView(this).apply {
            text = title
            textSize = if (isWideScreen) 25f else 23f
            setTextColor(dark)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        }
        headerRow.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        if (screenHistory.isNotEmpty()) {
            val backButton = Button(this).apply {
                text = "رجوع  ←"
                textSize = 16f
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(white)
                background = rounded(mauve, 14)
                minHeight = dp(48)
                setPadding(dp(12), dp(4), dp(12), dp(4))
                setOnClickListener { handleBackNavigation() }
            }
            headerRow.addView(backButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
                marginStart = dp(8)
            })
        }
        header.addView(headerRow)
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
    }

    private fun handleBackNavigation() {
        if (hasUnsavedFormChanges) {
            AlertDialog.Builder(this)
                .setTitle("تعديلات غير محفوظة")
                .setMessage("لديكِ تغييرات لم تُحفظ بعد. هل تريدين الرجوع وتجاهل التعديلات؟")
                .setNegativeButton("البقاء في الصفحة", null)
                .setPositiveButton("تجاهل والرجوع") { _, _ ->
                    hasUnsavedFormChanges = false
                    performBackStep()
                }
                .show()
            return
        }
        performBackStep()
    }

    private fun performBackStep() {
        if (screenHistory.isNotEmpty()) {
            setContentView(screenHistory.removeLast())
        } else {
            backPressedCallback.isEnabled = false
            onBackPressedDispatcher.onBackPressed()
            backPressedCallback.isEnabled = true
        }
    }

    private fun text(value: String, size: Float = 15f, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(if (bold) dark else muted)
            gravity = Gravity.RIGHT
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(5))
            includeFontPadding = true
        }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 18f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(white)
            background = rounded(mauve, 16)
            elevation = dp(2).toFloat()
            minHeight = dp(64)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
                bottomMargin = dp(7)
            }
            setOnClickListener { action() }
        }

    private fun field(label: String, hint: String = ""): EditText {
        root.addView(text(label, 17f, true), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(3)
        })
        return EditText(this).apply {
            this.hint = hint.ifBlank { label }
            textSize = 18f
            setTextColor(dark)
            setHintTextColor(0xFFAAA0A2.toInt())
            setSingleLine(false)
            minHeight = dp(62)
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(white, 14)
            elevation = dp(1).toFloat()
            root.addView(this, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(4)
            })
        }
    }

    private fun showImagePreview(target: ImageView?, path: String) {
        val view = target ?: return
        val file = if (path.isNotBlank()) File(path) else null
        view.visibility = if (file != null && file.exists()) {
            view.setImageURI(Uri.fromFile(file))
            View.VISIBLE
        } else {
            view.setImageDrawable(null)
            View.GONE
        }
    }

    private fun addImageSlot(target: LinearLayout, path: String, onReady: (ImageView) -> Unit) {
        val heightDp = if (isWideScreen) 230 else 190
        val preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp)).apply { bottomMargin = dp(10) }
            background = rounded(white, 16)
            visibility = View.GONE
        }
        target.addView(preview)
        onReady(preview)
        showImagePreview(preview, path)
    }

    private fun renderExtraImagesEditor() {
        val container = extraImagesContainer ?: return
        container.removeAllViews()
        extraImagesList.forEachIndexed { index, path ->
            val file = File(path)
            if (!file.exists()) return@forEachIndexed
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = rounded(white, 16)
                elevation = dp(1).toFloat()
            }
            itemBox.addView(text("صورة إضافية #${index + 1}", 15f, true))
            itemBox.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(if (isWideScreen) 200 else 165)).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(8)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageURI(Uri.fromFile(file))
            })
            itemBox.addView(button("حذف الصورة الإضافية #${index + 1}") {
                extraImagesList.removeAt(index)
                hasUnsavedFormChanges = true
                renderExtraImagesEditor()
            })
            container.addView(itemBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun card(order: Order) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(white, 18)
            elevation = dp(2).toFloat()
        }
        val days = daysUntil(order.due)
        val dueLabel = when {
            order.status == "تم التسليم" -> "تم التسليم"
            days < 0 -> "متأخر ${-days} يوم"
            days == 0 -> "التسليم النهارده"
            else -> "باقي $days يوم"
        }
        val coverPath = order.imagePath.ifBlank { order.fittingImagePath }
        if (coverPath.isNotBlank()) {
            val f = File(coverPath)
            if (f.exists()) {
                box.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(if (isWideScreen) 210 else 170))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageURI(Uri.fromFile(f))
                })
            }
        }
        box.addView(text("${order.customer} — ${order.item}", 18f, true))
        box.addView(text("الموديل: ${order.model.ifBlank { "غير محدد" }}", 16f))
        if (order.fitting.isNotBlank()) {
            box.addView(text("البروفة: ${order.fitting}", 15f, true))
        }
        box.addView(text("التسليم: ${order.due}   |   $dueLabel", 14f, true))
        box.addView(text("الحالة: ${order.status}", 16f))
        val financialNote = when {
            order.hasNoDeposit -> "بدون عربون — المتبقي: ${money(order.remaining)} ج.م"
            order.hasRemainingBalance -> "المتبقي: ${money(order.remaining)} ج.م"
            else -> "خالص الحساب"
        }
        box.addView(text(financialNote, 15f, order.hasNoDeposit || order.hasRemainingBalance))
        val photosCount = order.allImages.size
        if (photosCount > 0) {
            box.addView(text("الصور المرفقة: $photosCount", 14f))
        }
        box.addView(button("فتح الكارت وتعديل البيانات") { showOrder(order) })
        root.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun summaryTile(parent: LinearLayout, title: String, count: Int, color: Int, action: () -> Unit) {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(14), dp(10), dp(14))
            background = rounded(color, 18)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        tile.addView(TextView(this).apply {
            text = count.toString()
            textSize = 27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(dark)
            gravity = Gravity.CENTER
        })
        tile.addView(TextView(this).apply {
            text = title
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(dark)
            gravity = Gravity.CENTER
        })
        parent.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })
    }

    private fun renderFinancialSummary(activeOrders: List<Order>) {
        val totalPrice = activeOrders.sumOf { it.price }
        val totalDeposit = activeOrders.sumOf { it.deposit }
        val totalRemaining = activeOrders.sumOf { it.remaining }
        val noDepositOrders = activeOrders.filter { it.hasNoDeposit }
        val withRemainingOrders = activeOrders.filter { it.hasRemainingBalance }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(white, 18)
            elevation = dp(2).toFloat()
        }
        box.addView(text("الملخص المالي للطلبات النشطة", 19f, true))
        box.addView(text("إجمالي قيمة الطلبات: ${money(totalPrice)} ج.م", 16f, true))
        box.addView(text("إجمالي العربون المحصّل: ${money(totalDeposit)} ج.م", 16f))
        box.addView(text("إجمالي المتبقي المستحق: ${money(totalRemaining)} ج.م", 17f, true))
        box.addView(
            text(
                "بدون عربون: ${noDepositOrders.size} طلب  |  عليها متبقي: ${withRemainingOrders.size} طلب",
                15f,
                noDepositOrders.isNotEmpty() || withRemainingOrders.isNotEmpty()
            )
        )
        if (noDepositOrders.isNotEmpty()) {
            box.addView(button("عرض الطلبات بدون عربون (${noDepositOrders.size})") { showOrders(noDepositOrders) })
        }
        if (withRemainingOrders.isNotEmpty()) {
            box.addView(button("عرض الطلبات التي عليها متبقي (${withRemainingOrders.size})") { showOrders(withRemainingOrders) })
        }
        root.addView(box, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(10)
        })
    }

    private fun showDashboard() {
        hasUnsavedFormChanges = false
        base("أهلاً بيكي في الأتيليه 🌷")
        root.addView(text(SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar")).format(Date()), 16f))
        val orders = db.all()
        val today = dateFmt.format(Date())
        val active = orders.filter { !it.isClosed }
        val dueToday = active.filter { it.due == today }
        val fittingsToday = active.filter { it.fitting == today }
        val late = active.filter { daysUntil(it.due) < 0 }
        val urgent = active.filter { daysUntil(it.due) in 0..5 }

        root.addView(text("ملخص الشغل", 20f, true))
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(row1)
        summaryTile(row1, "تسليم النهارده", dueToday.size, 0xFFF5E5E3.toInt()) { showOrders(dueToday) }
        summaryTile(row1, "بروفات النهارده", fittingsToday.size, 0xFFF7EEDC.toInt()) { showOrders(fittingsToday) }

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(row2)
        summaryTile(row2, "طلبات متأخرة", late.size, 0xFFF7E2E0.toInt()) { showOrders(late) }
        summaryTile(row2, "قرب موعدها", urgent.size, 0xFFE8EFE5.toInt()) { showOrders(urgent) }

        renderFinancialSummary(active)

        addGap(6)
        root.addView(button("＋ إضافة طلب جديد") { showForm(null) })
        addGap(4)
        root.addView(button("كل الطلبات والبحث") { showOrders(db.all()) })
        addGap(4)
        root.addView(button("دليل الزبائن ومقاساتهم") { showCustomers() })
        addGap(4)
        root.addView(button("النسخ الاحتياطي والإعدادات") { showBackupSettings() })

        root.addView(text("مواعيد محتاجة متابعة", 20f, true))
        val followUp = (late + urgent.filter { it !in late }).distinctBy { it.id }.sortedBy { it.due }
        if (followUp.isEmpty()) root.addView(text("مفيش مواعيد مستعجلة حاليًا ❤️", 16f))
        followUp.forEach { card(it) }

        root.addView(text("تسليمات النهارده", 20f, true))
        if (dueToday.isEmpty()) root.addView(text("مفيش تسليمات النهارده", 16f))
        dueToday.forEach { card(it) }

        root.addView(text("بروفات النهارده", 20f, true))
        if (fittingsToday.isEmpty()) root.addView(text("مفيش بروفات النهارده", 16f))
        fittingsToday.forEach { card(it) }
    }

    private fun showBackupSettings() {
        base("النسخ الاحتياطي")
        val ordersCount = db.all().size
        val imagesCount = backup.storedImagesCount()
        root.addView(text("احتفظي بنسخة من بيانات الأتيليه وصور الموديلات والبروفات في مكان آمن بشكل دوري.", 17f))
        root.addView(text(backup.lastBackupLabel(), 16f, true))
        root.addView(text("البيانات الحالية: $ordersCount طلب  |  $imagesCount ملف صورة محفوظ", 15f))
        addGap(8)
        root.addView(button("إنشاء نسخة احتياطية") { exportFile.launch("atelier-backup.zip") })
        addGap(8)
        root.addView(button("استعادة نسخة محفوظة") {
            val warningMessage = if (backup.hasRecordedBackup()) {
                "الاستعادة هتستبدل البيانات والصور الحالية بالبيانات الموجودة في النسخة المختارة، وهتعيد جدولة التذكيرات. هل تريدين المتابعة؟"
            } else {
                "تنبيه: لم يتم تسجيل نسخة احتياطية سابقة على هذا الجهاز. الاستعادة هتستبدل البيانات الحالية بالملف المختار. هل تريدين المتابعة؟"
            }
            AlertDialog.Builder(this)
                .setTitle("استعادة نسخة احتياطية")
                .setMessage(warningMessage)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("متابعة") { _, _ ->
                    importFile.launch(arrayOf("application/zip", "application/octet-stream"))
                }
                .show()
        })
        addGap(8)
    }

    private fun showOrders(orders: List<Order>) {
        base("كل الطلبات")
        root.addView(button("+ طلب جديد") { showForm(null) })
        val search = EditText(this).apply {
            hint = "ابحثي بالاسم أو رقم التليفون أو نوع القطعة"
            textSize = 18f
            minHeight = dp(62)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(white, 14)
            setText(lastSearchQuery)
        }
        root.addView(search)
        val countLabel = text("", 15f, true)
        root.addView(countLabel)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        fun render(q: String) {
            lastSearchQuery = q
            list.removeAllViews()
            val matched = orders.filter {
                it.customer.contains(q, true) ||
                    it.phone.contains(q, true) ||
                    it.item.contains(q, true)
            }
            countLabel.text = "النتائج الظاهرة: ${matched.size} من ${orders.size}"
            matched.forEach { o ->
                list.addView(button("${o.customer} — ${o.item} — ${o.due}") { showOrder(o) })
            }
        }
        render(lastSearchQuery)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render(s.toString()) }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun showCustomers() {
        base("دليل الزبائن")
        val all = db.all()
        val names = all.map { it.customer.trim() }.filter { it.isNotBlank() }.distinct().sorted()
        root.addView(text("عدد الزبائن: ${names.size}", 16f, true))
        if (names.isEmpty()) root.addView(text("لسه مفيش زبائن مسجلين"))
        names.forEach { name ->
            val count = all.count { it.customer.equals(name, true) }
            root.addView(button("$name  —  $count طلب") { showCustomerProfile(name) })
        }
    }

    private fun showCustomerProfile(name: String) {
        base("ملف الزبونة")
        val history = db.all().filter { it.customer.equals(name, true) }.sortedByDescending { it.id }
        val latest = history.firstOrNull()
        root.addView(text(name, 22f, true))
        root.addView(text("رقم الهاتف: ${latest?.phone.orEmpty()}"))
        root.addView(text("عدد الطلبات: ${history.size}"))
        if (latest != null) {
            root.addView(text("آخر مقاسات مسجلة:", 16f, true))
            root.addView(text(latest.measurements.ifBlank { "لا توجد مقاسات محفوظة" }))
            root.addView(button("نسخ مقاسات آخر طلب لطلب جديد") {
                showForm(null, name, latest.phone, latest.measurements)
            })
        }
        root.addView(text("سجل الطلبات", 17f, true))
        history.forEach { card(it) }
    }

    private fun normalizePhoneForWhatsApp(rawPhone: String): String {
        val digits = rawPhone.filter { it.isDigit() }
        return when {
            digits.isEmpty() -> ""
            digits.startsWith("00") -> digits.removePrefix("00")
            digits.startsWith("01") && digits.length == 11 -> "2$digits"
            else -> digits
        }
    }

    private fun openWhatsAppForOrder(order: Order) {
        val phone = normalizePhoneForWhatsApp(order.phone)
        if (phone.isBlank()) {
            Toast.makeText(this, "لا يوجد رقم هاتف مسجل للزبونة", Toast.LENGTH_SHORT).show()
            return
        }
        val fittingPart = if (order.fitting.isNotBlank()) " — البروفة: ${order.fitting}" else ""
        val message = "أهلاً ${order.customer}، بخصوص طلب (${order.item})$fittingPart — موعد التسليم: ${order.due}"
        val uri = Uri.parse("https://wa.me/$phone?text=${Uri.encode(message)}")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح واتساب على الجهاز", Toast.LENGTH_SHORT).show()
        }
    }

    private fun callCustomer(rawPhone: String) {
        val digits = rawPhone.filter { it.isDigit() || it == '+' }
        if (digits.isBlank()) {
            Toast.makeText(this, "لا يوجد رقم هاتف مسجل للزبونة", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح شاشة الاتصال", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showOrder(o: Order) {
        base("كارت الطلب #${o.id}")
        root.addView(text("الزبونة: ${o.customer}", 20f, true))
        root.addView(text("الموبايل: ${o.phone}"))
        root.addView(text("القطعة: ${o.item}"))
        root.addView(text("الموديل: ${o.model}"))
        val photoHeight = if (isWideScreen) 280 else 240
        if (o.imagePath.isNotBlank()) {
            val imgFile = File(o.imagePath)
            if (imgFile.exists()) {
                root.addView(text("صورة الموديل", 15f, true))
                root.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(photoHeight))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageURI(Uri.fromFile(imgFile))
                })
            }
        }
        if (o.fittingImagePath.isNotBlank()) {
            val fitFile = File(o.fittingImagePath)
            if (fitFile.exists()) {
                root.addView(text("صورة البروفة / التعديلات", 15f, true))
                root.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(photoHeight))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageURI(Uri.fromFile(fitFile))
                })
            }
        }
        o.extraImagePaths.forEachIndexed { idx, path ->
            val extraFile = File(path)
            if (extraFile.exists()) {
                root.addView(text("صورة إضافية #${idx + 1}", 15f, true))
                root.addView(ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(photoHeight))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageURI(Uri.fromFile(extraFile))
                })
            }
        }
        root.addView(text("المقاسات:\n${o.measurements}"))
        root.addView(text("استلام الطلب: ${o.received}"))
        root.addView(text("موعد البروفة: ${o.fitting}"))
        if (o.fittingNotes.isNotBlank()) {
            root.addView(text("ملاحظات البروفة:\n${o.fittingNotes}", 16f, true))
        }
        root.addView(text("موعد التسليم: ${o.due}", 16f, true))
        root.addView(text("السعر: ${money(o.price)} ج.م — العربون: ${money(o.deposit)} ج.م — المتبقي: ${money(o.remaining)} ج.م"))
        root.addView(text("الحالة: ${o.status}"))
        root.addView(text("ملاحظات: ${o.notes}"))
        root.addView(button("تواصل واتساب مع الزبونة") { openWhatsAppForOrder(o) })
        root.addView(button("اتصال هاتفي بالزبونة") { callCustomer(o.phone) })
        root.addView(button("تعديل الكارت") { showForm(o) })
        root.addView(button("حذف الطلب") {
            AlertDialog.Builder(this)
                .setMessage("متأكدة من حذف الطلب؟")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حذف") { _, _ ->
                    reminders.cancel(o.id)
                    db.delete(o.id)
                    hasUnsavedFormChanges = false
                    screenHistory.clear()
                    showDashboard()
                }
                .show()
        })
    }

    private fun attachDatePicker(input: EditText, allowEmpty: Boolean = false) {
        input.isFocusable = false
        input.isClickable = true
        input.setOnClickListener {
            val initial = try { dateFmt.parse(input.text.toString()) } catch (_: Exception) { null }
            val cal = Calendar.getInstance().apply { if (initial != null) time = initial }
            val picker = DatePickerDialog(
                this,
                { _, year, month, day ->
                    input.setText(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day))
                    hasUnsavedFormChanges = true
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            )
            if (allowEmpty) {
                picker.setButton(AlertDialog.BUTTON_NEUTRAL, "مسح") { _, _ ->
                    input.setText("")
                    hasUnsavedFormChanges = true
                }
            }
            picker.show()
        }
    }

    private fun watchDirty(vararg inputs: EditText) {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                hasUnsavedFormChanges = true
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        inputs.forEach { it.addTextChangedListener(watcher) }
    }

    private fun showForm(
        existing: Order?,
        presetName: String = "",
        presetPhone: String = "",
        presetMeasurements: String = ""
    ) {
        selectedImagePath = existing?.imagePath ?: ""
        selectedFittingImagePath = existing?.fittingImagePath ?: ""
        extraImagesList = existing?.extraImagePaths?.toMutableList() ?: mutableListOf()
        hasUnsavedFormChanges = false
        base(if (existing == null) "إضافة طلب جديد" else "تعديل الطلب")

        root.addView(text("أولاً: بيانات الزبونة", 19f, true))
        val customer = field("اسم الزبونة").apply { setText(existing?.customer ?: presetName) }
        val phone = field("رقم الموبايل").apply {
            setText(existing?.phone ?: presetPhone)
            inputType = InputType.TYPE_CLASS_PHONE
        }

        root.addView(text("ثانيًا: تفاصيل القطعة", 19f, true))
        val item = field("نوع القطعة", "فستان / بلوزة / بنطلون / عباية...").apply { setText(existing?.item ?: "") }
        val model = field("وصف الموديل").apply { setText(existing?.model ?: "") }

        root.addView(text("ثالثًا: المقاسات والصور والمواعيد", 19f, true))
        val measurements = field("المقاسات", "مثال: الصدر، الوسط، الأرداف، الكتف، الكم، الطول...").apply {
            minLines = 4
            setText(existing?.measurements ?: presetMeasurements)
        }

        root.addView(text("صورة الموديل", 14f, true))
        addImageSlot(root, selectedImagePath) { imagePreview = it }
        root.addView(button("اختيار صورة الموديل من الموبايل") { modelImagePicker.launch("image/*") })
        root.addView(button("إزالة صورة الموديل") {
            if (selectedImagePath.isNotBlank()) hasUnsavedFormChanges = true
            selectedImagePath = ""
            showImagePreview(imagePreview, "")
        })

        root.addView(text("صورة البروفة / التعديلات (اختياري)", 14f, true))
        addImageSlot(root, selectedFittingImagePath) { fittingImagePreview = it }
        root.addView(button("اختيار صورة البروفة أو القماش") { fittingImagePicker.launch("image/*") })
        root.addView(button("إزالة صورة البروفة") {
            if (selectedFittingImagePath.isNotBlank()) hasUnsavedFormChanges = true
            selectedFittingImagePath = ""
            showImagePreview(fittingImagePreview, "")
        })

        root.addView(text("صور إضافية (قماش / تفاصيل / تعديلات)", 14f, true))
        val extrasHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(extrasHolder)
        extraImagesContainer = extrasHolder
        renderExtraImagesEditor()
        root.addView(button("＋ إضافة صورة إضافية") { extraImagePicker.launch("image/*") })

        root.addView(text("المواعيد — اضغطي على التاريخ لاختياره من التقويم", 16f, true))
        val received = field("تاريخ استلام الطلب").apply { setText(existing?.received ?: dateFmt.format(Date())) }
        attachDatePicker(received)
        val fitting = field("موعد البروفة").apply { setText(existing?.fitting ?: "") }
        attachDatePicker(fitting, true)
        val fittingNotes = field("ملاحظات البروفة أو التعديلات المطلوبة").apply {
            minLines = 2
            setText(existing?.fittingNotes ?: "")
        }
        val due = field("موعد التسليم — مطلوب").apply { setText(existing?.due ?: "") }
        attachDatePicker(due)

        root.addView(text("رابعًا: الحساب", 19f, true))
        val price = field("السعر الإجمالي بالجنيه").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(if (existing == null) "" else existing.price.toString())
        }
        val deposit = field("العربون المدفوع").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(if (existing == null) "" else existing.deposit.toString())
        }

        root.addView(text("حالة الطلب", 14f, true))
        val statuses = listOf(
            "طلب جديد", "تم أخذ المقاسات", "جاري التفصيل", "جاهز للبروفة",
            "تعديلات بعد البروفة", "جاهز للتسليم", "تم التسليم", "ملغي"
        )
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, statuses)
            val selected = statuses.indexOf(existing?.status ?: "طلب جديد")
            setSelection(if (selected >= 0) selected else 0)
        }
        var spinnerInitialized = false
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (spinnerInitialized) hasUnsavedFormChanges = true
                spinnerInitialized = true
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(spinner, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) })

        val notes = field("ملاحظات عامة").apply { minLines = 2; setText(existing?.notes ?: "") }
        watchDirty(customer, phone, item, model, measurements, fittingNotes, price, deposit, notes)

        root.addView(button("حفظ الطلب") {
            val dueText = due.text.toString().trim()
            if (customer.text.isBlank() || dueText.isBlank() || !validDate(dueText)) {
                Toast.makeText(this, "اكتبي اسم الزبونة وموعد تسليم صحيح بصيغة YYYY-MM-DD", Toast.LENGTH_LONG).show()
                return@button
            }
            val total = price.text.toString().toDoubleOrNull() ?: 0.0
            val paid = deposit.text.toString().toDoubleOrNull() ?: 0.0
            if (total < 0 || paid < 0 || paid > total) {
                Toast.makeText(this, "راجعي السعر والعربون: العربون لا يمكن أن يزيد عن السعر", Toast.LENGTH_LONG).show()
                return@button
            }
            val chosenStatus = spinner.selectedItem.toString()
            val fittingText = fitting.text.toString().trim()
            val v = ContentValues().apply {
                put("customer", customer.text.toString().trim())
                put("phone", phone.text.toString().trim())
                put("item", item.text.toString().trim())
                put("model", model.text.toString().trim())
                put("measurements", measurements.text.toString().trim())
                put("received", received.text.toString().trim())
                put("fitting", fittingText)
                put("fitting_notes", fittingNotes.text.toString().trim())
                put("due", dueText)
                put("price", total)
                put("deposit", paid)
                put("status", chosenStatus)
                put("notes", notes.text.toString().trim())
                put("image_path", selectedImagePath)
                put("fitting_image_path", selectedFittingImagePath)
                put("extra_images", extraImagesList.joinToString("|"))
            }
            val orderId = if (existing != null) {
                db.update(existing.id, v)
                reminders.cancel(existing.id)
                existing.id
            } else {
                db.add(v)
            }
            reminders.schedule(
                orderId = orderId,
                customer = customer.text.toString().trim(),
                item = item.text.toString().trim(),
                due = dueText,
                fitting = fittingText,
                status = chosenStatus
            )
            hasUnsavedFormChanges = false
            Toast.makeText(this, "تم حفظ الطلب", Toast.LENGTH_SHORT).show()
            screenHistory.clear()
            showDashboard()
        })
        root.addView(button("إلغاء") { handleBackNavigation() })
    }

    private fun daysUntil(date: String): Int = try {
        val target = dateFmt.parse(date) ?: return 9999
        val a = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val b = Calendar.getInstance().apply {
            time = target
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        ((b.timeInMillis - a.timeInMillis) / 86_400_000L).toInt()
    } catch (_: Exception) {
        9999
    }

    private fun validDate(s: String): Boolean = try {
        dateFmt.parse(s) != null
    } catch (_: Exception) {
        false
    }

    private fun money(v: Double): String = String.format(Locale.US, "%.0f", v)
}
