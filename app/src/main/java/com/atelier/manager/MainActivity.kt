package com.atelier.manager

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.*

data class Order(
    val id: Long, val customer: String, val phone: String, val item: String,
    val model: String, val measurements: String, val received: String,
    val fitting: String, val due: String, val price: Double, val deposit: Double,
    val status: String, val notes: String, val imagePath: String
)

class AtelierDb(context: Context) : SQLiteOpenHelper(context, "atelier.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE orders(
            id INTEGER PRIMARY KEY AUTOINCREMENT, customer TEXT NOT NULL, phone TEXT,
            item TEXT, model TEXT, measurements TEXT, received TEXT, fitting TEXT,
            due TEXT NOT NULL, price REAL DEFAULT 0, deposit REAL DEFAULT 0,
            status TEXT DEFAULT 'طلب جديد', notes TEXT, image_path TEXT)""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE orders ADD COLUMN image_path TEXT")
    }
    fun add(values: ContentValues): Long = writableDatabase.insert("orders", null, values)
    fun update(id: Long, values: ContentValues) { writableDatabase.update("orders", values, "id=?", arrayOf(id.toString())) }
    fun delete(id: Long) { writableDatabase.delete("orders", "id=?", arrayOf(id.toString())) }
    fun all(): List<Order> {
        val list = mutableListOf<Order>()
        readableDatabase.rawQuery("SELECT * FROM orders ORDER BY due ASC", null).use { c ->
            while (c.moveToNext()) list.add(Order(
                c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "",
                c.getString(4) ?: "", c.getString(5) ?: "", c.getString(6) ?: "",
                c.getString(7) ?: "", c.getString(8) ?: "", c.getDouble(9), c.getDouble(10),
                c.getString(11) ?: "طلب جديد", c.getString(12) ?: "", c.getString(13) ?: ""
            ))
        }
        return list
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var db: AtelierDb
    private lateinit var root: LinearLayout
    private val beige = 0xFFF7F3F0.toInt()
    private val mauve = 0xFF8D656B.toInt()
    private val dark = 0xFF352D2F.toInt()
    private val muted = 0xFF817579.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int = 16): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    private fun addGap(height: Int = 12) {
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private var editingId: Long? = null
    private var selectedImagePath: String = ""
    private var imagePreview: ImageView? = null
    private val screenHistory = ArrayDeque<View>()

    private val modelImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val folder = java.io.File(filesDir, "model_images")
                if (!folder.exists()) folder.mkdirs()
                val destination = java.io.File(folder, "model_${System.currentTimeMillis()}.jpg")
                contentResolver.openInputStream(uri)?.use { input ->
                    destination.outputStream().use { output -> input.copyTo(output) }
                }
                selectedImagePath = destination.absolutePath
                showImagePreview(selectedImagePath)
            } catch (e: Exception) {
                Toast.makeText(this, "تعذر حفظ الصورة: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) copyDb(uri, true)
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyDb(uri, false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = AtelierDb(this)
        window.statusBarColor = beige
        window.navigationBarColor = beige
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 55)
        }
        showDashboard()
    }

    private fun base(title: String) {
        // Keep the previous complete screen so the in-app Back button and Android Back
        // restore the exact previous interface (including its current scroll position).
        val content = findViewById<ViewGroup>(android.R.id.content)
        if (content.childCount > 0) {
            val previous = content.getChildAt(0)
            if (previous != null) screenHistory.addLast(previous)
        }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
            setBackgroundColor(beige)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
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
            textSize = 23f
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
                setOnClickListener { goBackScreen() }
            }
            headerRow.addView(backButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
                marginStart = dp(8)
            })
        }
        header.addView(headerRow)
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
    }

    private fun goBackScreen() {
        if (screenHistory.isNotEmpty()) {
            val previous = screenHistory.removeLast()
            setContentView(previous)
        } else {
            showDashboard()
        }
    }

    @Deprecated("Deprecated in Android API; kept for compatibility with Android 12")
    override fun onBackPressed() {
        if (screenHistory.isNotEmpty()) {
            goBackScreen()
        } else {
            super.onBackPressed()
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
            // Consistent breathing room between every action button on every screen.
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
                bottomMargin = dp(7)
            }
            setOnClickListener { action() }
        }

    private fun field(label: String, hint: String = ""): EditText {
        val labelView = text(label, 17f, true)
        root.addView(labelView, LinearLayout.LayoutParams(-1, -2).apply {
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

    private fun showImagePreview(path: String) {
        val target = imagePreview ?: return
        if (path.isNotBlank()) {
            val file = java.io.File(path)
            if (file.exists()) {
                target.setImageURI(Uri.fromFile(file))
                target.visibility = View.VISIBLE
            } else target.visibility = View.GONE
        } else target.visibility = View.GONE
    }

    private fun addModelImage(target: LinearLayout, path: String) {
        val preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(-1, dp(190)).apply { bottomMargin = dp(10) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(white, 16)
            visibility = View.GONE
        }
        target.addView(preview)
        imagePreview = preview
        showImagePreview(path)
    }

    private fun card(order: Order) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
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
        if (order.imagePath.isNotBlank()) {
            val photo = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(170))
                scaleType = ImageView.ScaleType.CENTER_CROP
                val f = java.io.File(order.imagePath)
                if (f.exists()) setImageURI(Uri.fromFile(f))
            }
            box.addView(photo)
        }
        box.addView(text("${order.customer} — ${order.item}", 18f, true))
        box.addView(text("الموديل: ${order.model.ifBlank { "غير محدد" }}", 16f))
        box.addView(text("التسليم: ${order.due}   |   $dueLabel", 14f, true))
        box.addView(text("الحالة: ${order.status}", 16f))
        box.addView(text("المتبقي: ${money(order.price - order.deposit)} ج.م"))
        box.addView(button("فتح الكارت وتعديل البيانات") { showOrder(order) })
        val lp = LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(12)
        root.addView(box, lp)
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

    private fun showDashboard() {
        base("أهلاً بيكي في الأتيليه 🌷")
        root.addView(text(SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar")).format(Date()), 16f))
        val orders = db.all()
        val today = dateFmt.format(Date())
        val active = orders.filter { it.status != "تم التسليم" && it.status != "ملغي" }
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

        addGap(8)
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
        root.addView(text("احتفظي بنسخة من بيانات الأتيليه وصور الموديلات في مكان آمن بشكل دوري.", 17f))
        addGap(8)
        root.addView(button("إنشاء نسخة احتياطية") { exportFile.launch("atelier-backup.zip") })
        addGap(8)
        root.addView(button("استعادة نسخة محفوظة") {
            AlertDialog.Builder(this)
                .setTitle("استعادة نسخة احتياطية")
                .setMessage("الاستعادة هتستبدل البيانات الحالية بالبيانات الموجودة في النسخة. هل تريدين المتابعة؟")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("متابعة") { _, _ -> importFile.launch(arrayOf("application/zip", "application/octet-stream")) }
                .show()
        })
        addGap(8)
    }

    private fun showOrders(orders: List<Order>) {
        base("كل الطلبات")
        root.addView(button("+ طلب جديد") { showForm(null) })
        val search = EditText(this).apply {
            hint = "ابحثي بالاسم أو رقم التليفون"
            textSize = 18f
            minHeight = dp(62)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(white, 14)
        }
        root.addView(search)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        fun render(q: String) {
            list.removeAllViews()
            orders.filter { it.customer.contains(q, true) || it.phone.contains(q, true) }.forEach { o ->
                val b = button("${o.customer} — ${o.item} — ${o.due}") { showOrder(o) }
                list.addView(b)
            }
        }
        render("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render(s.toString()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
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

    private fun showOrder(o: Order) {
        base("كارت الطلب #${o.id}")
        root.addView(text("الزبونة: ${o.customer}", 20f, true))
        root.addView(text("الموبايل: ${o.phone}"))
        root.addView(text("القطعة: ${o.item}"))
        root.addView(text("الموديل: ${o.model}"))
        if (o.imagePath.isNotBlank() && java.io.File(o.imagePath).exists()) {
            val photo = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(240))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageURI(Uri.fromFile(java.io.File(o.imagePath)))
            }
            root.addView(photo)
        }
        root.addView(text("المقاسات:\n${o.measurements}"))
        root.addView(text("استلام الطلب: ${o.received}"))
        root.addView(text("موعد البروفة: ${o.fitting}"))
        root.addView(text("موعد التسليم: ${o.due}", 16f, true))
        root.addView(text("السعر: ${money(o.price)} ج.م — العربون: ${money(o.deposit)} ج.م"))
        root.addView(text("الحالة: ${o.status}"))
        root.addView(text("ملاحظات: ${o.notes}"))
        root.addView(button("تعديل الكارت") { showForm(o) })
        root.addView(button("حذف الطلب") {
            AlertDialog.Builder(this).setMessage("متأكدة من حذف الطلب؟")
                .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ -> cancelReminders(o.id); db.delete(o.id); showDashboard() }.show()
        })
    }


    private fun attachDatePicker(input: EditText, allowEmpty: Boolean = false) {
        input.isFocusable = false
        input.isClickable = true
        input.setOnClickListener {
            val initial = try { dateFmt.parse(input.text.toString()) } catch (_: Exception) { null }
            val cal = Calendar.getInstance().apply { if (initial != null) time = initial }
            val picker = DatePickerDialog(this, { _, year, month, day ->
                input.setText(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day))
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            if (allowEmpty) picker.setButton(AlertDialog.BUTTON_NEUTRAL, "مسح") { _, _ -> input.setText("") }
            picker.show()
        }
    }

    private fun showForm(existing: Order?, presetName: String = "", presetPhone: String = "", presetMeasurements: String = "") {
        editingId = existing?.id
        selectedImagePath = existing?.imagePath ?: ""
        base(if (existing == null) "إضافة طلب جديد" else "تعديل الطلب")
        root.addView(text("أولاً: بيانات الزبونة", 19f, true))
        val customer = field("اسم الزبونة").apply { setText(existing?.customer ?: presetName) }
        val phone = field("رقم الموبايل").apply { setText(existing?.phone ?: presetPhone); inputType = 3 }
        root.addView(text("ثانيًا: تفاصيل القطعة", 19f, true))
        val item = field("نوع القطعة", "فستان / بلوزة / بنطلون / عباية...").apply { setText(existing?.item ?: "") }
        val model = field("وصف الموديل").apply { setText(existing?.model ?: "") }
        root.addView(text("ثالثًا: المقاسات والمواعيد", 19f, true))
        val measurements = field("المقاسات", "مثال: الصدر، الوسط، الأرداف، الكتف، الكم، الطول...").apply {
            minLines = 4
            setText(existing?.measurements ?: presetMeasurements)
        }
        root.addView(text("صورة الموديل", 14f, true))
        addModelImage(root, selectedImagePath)
        root.addView(button("اختيار صورة الموديل من الموبايل") { modelImagePicker.launch("image/*") })
        root.addView(button("إزالة الصورة") {
            selectedImagePath = ""
            imagePreview?.setImageDrawable(null)
            imagePreview?.visibility = View.GONE
        })
        root.addView(text("المواعيد — اضغطي على التاريخ لاختياره من التقويم", 16f, true))
        val received = field("تاريخ استلام الطلب").apply { setText(existing?.received ?: dateFmt.format(Date())) }
        attachDatePicker(received)
        val fitting = field("موعد البروفة").apply { setText(existing?.fitting ?: "") }
        attachDatePicker(fitting, true)
        val due = field("موعد التسليم — مطلوب").apply { setText(existing?.due ?: "") }
        attachDatePicker(due)
        root.addView(text("رابعًا: الحساب", 19f, true))
        val price = field("السعر الإجمالي بالجنيه").apply { inputType = 8194; setText(if (existing == null) "" else existing.price.toString()) }
        val deposit = field("العربون المدفوع").apply { inputType = 8194; setText(if (existing == null) "" else existing.deposit.toString()) }
        root.addView(text("حالة الطلب", 14f, true))
        val statuses = listOf("طلب جديد", "تم أخذ المقاسات", "جاري التفصيل", "جاهز للبروفة", "تعديلات بعد البروفة", "جاهز للتسليم", "تم التسليم", "ملغي")
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, statuses)
        val selected = statuses.indexOf(existing?.status ?: "طلب جديد")
        spinner.setSelection(if (selected >= 0) selected else 0)
        root.addView(spinner, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) })
        val notes = field("ملاحظات").apply { minLines = 2; setText(existing?.notes ?: "") }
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
            val v = ContentValues().apply {
                put("customer", customer.text.toString()); put("phone", phone.text.toString())
                put("item", item.text.toString()); put("model", model.text.toString())
                put("measurements", measurements.text.toString()); put("received", received.text.toString())
                put("fitting", fitting.text.toString()); put("due", dueText)
                put("price", total)
                put("deposit", paid)
                put("status", spinner.selectedItem.toString()); put("notes", notes.text.toString())
                put("image_path", selectedImagePath)
            }
            val id = existing?.id ?: db.add(v)
            if (existing != null) {
                db.update(existing.id, v)
                cancelReminders(existing.id)
            }
            scheduleReminders(id, customer.text.toString(), item.text.toString(), dueText, spinner.selectedItem.toString())
            Toast.makeText(this, "تم حفظ الطلب", Toast.LENGTH_SHORT).show()
            showDashboard()
        })
        root.addView(button("إلغاء") { goBackScreen() })
    }

    private fun cancelReminders(id: Long) {
        val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
        for (days in listOf(5, 3, 1, 0)) {
            val requestCode = (id * 10 + days).toInt()
            val intent = Intent(this, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarm.cancel(pi)
            pi.cancel()
        }
    }

    private fun scheduleReminders(id: Long, customer: String, item: String, due: String, status: String) {
        if (status == "تم التسليم" || status == "ملغي") {
            cancelReminders(id)
            return
        }
        val cal = Calendar.getInstance()
        try {
            val parsed = dateFmt.parse(due) ?: return
            for (days in listOf(5, 3, 1, 0)) {
                cal.time = parsed
                cal.set(Calendar.HOUR_OF_DAY, 9); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
                cal.add(Calendar.DAY_OF_MONTH, -days)
                if (cal.timeInMillis <= System.currentTimeMillis()) continue
                val intent = Intent(this, ReminderReceiver::class.java).apply {
                    putExtra("title", if (days == 0) "موعد التسليم النهارده" else "تذكير: باقي $days أيام")
                    putExtra("message", "$customer — $item — موعد التسليم: $due")
                    putExtra("notificationId", (id * 10 + days).toInt())
                }
                val pi = PendingIntent.getBroadcast(this, (id * 10 + days).toInt(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
                if (Build.VERSION.SDK_INT >= 23) alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                else alarm.set(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            }
        } catch (_: Exception) {}
    }

    private fun daysUntil(date: String): Int = try {
        val target = dateFmt.parse(date)!!
        val a = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val b = Calendar.getInstance().apply { time = target; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        ((b.timeInMillis - a.timeInMillis) / 86400000L).toInt()
    } catch (_: Exception) { 9999 }

    private fun validDate(s: String): Boolean = try { dateFmt.isLenient = false; dateFmt.parse(s) != null } catch (_: Exception) { false }
    private fun money(v: Double) = String.format(Locale.US, "%.0f", v)

    private fun copyDb(uri: Uri, export: Boolean) {
        try {
            val dbFile = getDatabasePath("atelier.db")
            val imagesDir = java.io.File(filesDir, "model_images")
            if (export) {
                db.close()
                contentResolver.openOutputStream(uri)?.use { raw ->
                    java.util.zip.ZipOutputStream(raw).use { zip ->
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
                db = AtelierDb(this)
                Toast.makeText(this, "تم إنشاء نسخة احتياطية تشمل البيانات والصور", Toast.LENGTH_LONG).show()
            } else {
                db.close()
                val restoreDir = java.io.File(cacheDir, "atelier_restore").apply {
                    deleteRecursively()
                    mkdirs()
                }
                contentResolver.openInputStream(uri)?.use { raw ->
                    java.util.zip.ZipInputStream(raw).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val name = entry.name.replace("\\", "/")
                            val allowed = name == "atelier.db" || name.startsWith("model_images/")
                            if (allowed && !name.contains("../") && !name.startsWith("/")) {
                                val out = java.io.File(restoreDir, name)
                                out.parentFile?.mkdirs()
                                if (!entry.isDirectory) out.outputStream().use { zip.copyTo(it) }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
                val restoredDb = java.io.File(restoreDir, "atelier.db")
                if (!restoredDb.exists()) throw IllegalArgumentException("ملف النسخة الاحتياطية غير صالح")
                restoredDb.copyTo(dbFile, overwrite = true)
                imagesDir.deleteRecursively()
                val restoredImages = java.io.File(restoreDir, "model_images")
                if (restoredImages.exists()) restoredImages.copyRecursively(imagesDir, overwrite = true)
                restoreDir.deleteRecursively()
                db = AtelierDb(this)
                Toast.makeText(this, "تمت استعادة البيانات والصور", Toast.LENGTH_LONG).show()
                showDashboard()
            }
        } catch (e: Exception) {
            try { db = AtelierDb(this) } catch (_: Exception) {}
            Toast.makeText(this, "تعذر تنفيذ العملية: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

}
