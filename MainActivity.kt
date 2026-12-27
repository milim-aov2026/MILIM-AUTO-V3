package vn.milim.auto

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.app.AlertDialog
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.BufferedReader
import java.io.InputStreamReader

data class AccountRow(val username: String, var password: String, var status: String = "Chưa xử lý")
data class WorkflowStep(
    var title: String,
    var note: String = "",
    var completed: Boolean = false,
    var referenceText: String = "",
    var referenceBrightness: Int = -1,
    var referenceContrast: Int = -1,
    var referenceColors: String = ""
)
data class Workflow(var id: String, var name: String, var description: String, var delayMs: Long = 1500L, val steps: MutableList<WorkflowStep> = mutableListOf())

class MainActivity : Activity() {
    private val accounts = mutableListOf<AccountRow>()
    private lateinit var listBox: LinearLayout
    private lateinit var summary: TextView
    private lateinit var workflowBox: LinearLayout
    private val workflows = mutableListOf<Workflow>()
    private val expandedWorkflowIds = mutableSetOf<String>()
    private val expandedAccountNames = mutableSetOf<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lockedWorkflowIds = mutableSetOf<String>()
    private var transitionDelayMs = 1500L
    private lateinit var speedButton: Button
    private lateinit var accountModeButton: Button
    private var accountMode: String = "THỦ CÔNG"
    private var pendingReferenceStep: WorkflowStep? = null
    private var pendingCompareStep: WorkflowStep? = null
    private val prefs by lazy { getSharedPreferences("milim_v3", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        restoreStatuses()
        restoreWorkflows()
        transitionDelayMs = prefs.getLong("workflow_transition_delay", 1500L).coerceIn(500L, 3000L)
        accountMode = prefs.getString("account_mode", "THỦ CÔNG") ?: "THỦ CÔNG"
        if (::speedButton.isInitialized) speedButton.text = "NHỊP CHUYỂN BƯỚC: " + when (transitionDelayMs) { 500L -> "NHANH (0,5 GIÂY)"; 3000L -> "CHẬM (3 GIÂY)"; else -> "VỪA (1,5 GIÂY)" }
        render()
        renderWorkflows()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 24)
            setBackgroundColor(Color.rgb(11, 14, 29))
        }
        scroll.addView(page)
        setContentView(scroll)

        page.addView(label("MILIM AUTO V3", 26f, Color.rgb(190, 145, 255)))
        page.addView(label("QUẢN LÝ TÀI KHOẢN • ANDROID", 12f, Color.LTGRAY))
        summary = label("Tổng: 0   Chưa xử lý: 0   Xong: 0   Lỗi: 0", 14f, Color.WHITE)
        summary.setPadding(0, 22, 0, 18)
        page.addView(summary)

        val importBtn = button("NHẬP FILE TXT (TK|MK)") { chooseFile() }
        page.addView(importBtn)
        val overlayBtn = button("BẬT / TẮT CỬA SỔ NỔI") { toggleOverlay() }
        page.addView(overlayBtn)
        accountModeButton = button("CHẾ ĐỘ TÀI KHOẢN: $accountMode") { chooseAccountMode() }
        page.addView(accountModeButton)
        page.addView(button("CHỌN TÀI KHOẢN TIẾP THEO") { selectNextPending() })
        page.addView(button("MỞ LIÊN QUÂN") {
            val launch = packageManager.getLaunchIntentForPackage("com.garena.game.kgvn")
            if (launch != null) startActivity(launch)
            else toast("Không tìm thấy Liên Quân Mobile trên máy.")
        })

        page.addView(label("NHẬN DIỆN MÀN HÌNH", 17f, Color.rgb(190, 145, 255)).apply { setPadding(0, 18, 0, 6) })
        page.addView(label("Chọn ảnh chụp màn hình game hoặc MILIM để đọc chữ, phân tích màu và độ sáng.", 12f, Color.rgb(190, 198, 220)))
        page.addView(button("PHÂN TÍCH ẢNH MÀN HÌNH") { chooseScreenshot() })

        page.addView(label("KỊCH BẢN SỰ KIỆN", 17f, Color.rgb(190, 145, 255)).apply { setPadding(0, 18, 0, 6) })
        page.addView(label("Ghi mẫu màn hình một lần cho từng bước; về sau chọn ảnh chụp để đối chiếu. Tool không tự chạm/đăng nhập trong game.", 12f, Color.rgb(190, 198, 220)))
        speedButton = button("NHỊP CHUYỂN BƯỚC: VỪA (1,5 GIÂY)") { chooseWorkflowSpeed() }
        page.addView(speedButton)
        page.addView(button("+ TẠO KỊCH BẢN SỰ KIỆN") { createWorkflow() })
        workflowBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(workflowBox)

        page.addView(label("TÀI KHOẢN", 17f, Color.rgb(190, 145, 255)).apply { setPadding(0, 18, 0, 6) })
        page.addView(button("XÓA DANH SÁCH ĐANG NẠP") {
            accounts.clear()
            prefs.edit().remove("users").remove("statuses").remove("selected_user").apply()
            render()
        })
        page.addView(label(
            "Cách dùng: nhập TXT, chọn tài khoản, sao chép TK/MK rồi tự đăng nhập trong game. " +
            "Sau khi tự đăng xuất, cập nhật trạng thái và chọn tài khoản tiếp theo.",
            13f, Color.rgb(190, 198, 220)
        ).apply { setPadding(0, 18, 0, 18) })

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(listBox)
    }

    private fun label(text: String, size: Float, color: Int) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
    }

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(62, 43, 105))
        setOnClickListener { action() }
        val p = LinearLayout.LayoutParams(-1, -2)
        p.setMargins(0, 7, 0, 7)
        layoutParams = p
    }

    private fun chooseAccountMode() {
        val options = arrayOf("THỦ CÔNG — tự chuyển và đăng nhập", "TỰ ĐỘNG — tự xếp hàng, cập nhật trạng thái")
        val selected = if (accountMode == "TỰ ĐỘNG") 1 else 0
        AlertDialog.Builder(this).setTitle("Chế độ chuyển tài khoản")
            .setSingleChoiceItems(options, selected) { dialog, which ->
                accountMode = if (which == 1) "TỰ ĐỘNG" else "THỦ CÔNG"
                prefs.edit().putString("account_mode", accountMode).apply()
                accountModeButton.text = "CHẾ ĐỘ TÀI KHOẢN: $accountMode"
                dialog.dismiss()
                toast(if (which == 1) "Bật quản lý hàng chờ tự động. Việc đăng xuất/đăng nhập vẫn do bạn thực hiện." else "Đã chuyển về chế độ thủ công.")
            }.setNegativeButton("Đóng", null).show()
    }

    private fun createWorkflow() {
        val name = EditText(this).apply { hint = "Tên sự kiện / kịch bản" }
        val desc = EditText(this).apply { hint = "Mô tả (không bắt buộc)" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0); addView(name); addView(desc) }
        AlertDialog.Builder(this).setTitle("Tạo kịch bản mới").setView(box)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Tạo") { _, _ ->
                val title = name.text.toString().trim()
                if (title.isBlank()) { toast("Hãy nhập tên kịch bản."); return@setPositiveButton }
                workflows.add(Workflow(java.util.UUID.randomUUID().toString(), title, desc.text.toString().trim(), transitionDelayMs))
                saveWorkflows(); renderWorkflows(); toast("Đã tạo kịch bản.")
            }.show()
    }

    private fun addWorkflowStep(workflow: Workflow) {
        val title = EditText(this).apply { hint = "Tên bước cần thực hiện" }
        val note = EditText(this).apply { hint = "Ghi chú / điều kiện xác nhận (không bắt buộc)" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0); addView(title); addView(note) }
        AlertDialog.Builder(this).setTitle("Thêm bước vào ${workflow.name}").setView(box)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu bước") { _, _ ->
                val value = title.text.toString().trim()
                if (value.isBlank()) { toast("Tên bước không được để trống."); return@setPositiveButton }
                workflow.steps.add(WorkflowStep(value, note.text.toString().trim()))
                saveWorkflows(); renderWorkflows()
            }.show()
    }

    private fun editWorkflow(workflow: Workflow) {
        val name = EditText(this).apply { setText(workflow.name); hint = "Tên kịch bản" }
        val desc = EditText(this).apply { setText(workflow.description); hint = "Mô tả" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0); addView(name); addView(desc) }
        AlertDialog.Builder(this).setTitle("Sửa kịch bản").setView(box)
            .setNegativeButton("Hủy", null).setPositiveButton("Lưu") { _, _ ->
                if (name.text.toString().trim().isNotBlank()) workflow.name = name.text.toString().trim()
                workflow.description = desc.text.toString().trim()
                saveWorkflows(); renderWorkflows()
            }.show()
    }

    private fun renderWorkflows() {
        if (!::workflowBox.isInitialized) return
        workflowBox.removeAllViews()
        if (workflows.isEmpty()) {
            workflowBox.addView(label("Chưa có kịch bản nào.", 12f, Color.LTGRAY))
            return
        }
        workflows.forEach { workflow ->
            val expanded = workflow.id in expandedWorkflowIds
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(Color.rgb(25, 29, 49))
            }
            val done = workflow.steps.count { it.completed }
            val header = smallButton((if (expanded) "▼  " else "▶  ") + workflow.name + "   •   ${workflow.steps.size} bước ($done xong)") {
                if (expanded) expandedWorkflowIds.remove(workflow.id) else expandedWorkflowIds.add(workflow.id)
                renderWorkflows()
            }
            header.textSize = 13f
            card.addView(header)
            if (expanded) {
                if (workflow.description.isNotBlank()) card.addView(label(workflow.description, 12f, Color.LTGRAY))
                card.addView(label("Nhịp riêng: ${formatDelay(workflow.delayMs)}", 11f, Color.rgb(190, 170, 225)))
                card.addView(smallButton("Tùy chỉnh kịch bản") { customizeWorkflow(workflow) })
                card.addView(smallButton("+ Thêm bước") { addWorkflowStep(workflow) })
                val nextStepIndex = workflow.steps.indexOfFirst { !it.completed }
                workflow.steps.forEachIndexed { index, step ->
                    val line = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 5, 4, 5) }
                    val isCurrent = index == nextStepIndex && workflow.id !in lockedWorkflowIds
                    val stateText = when {
                        step.completed -> "✓ ${index + 1}. ${step.title} — HOÀN THÀNH"
                        isCurrent -> "▶ ${index + 1}. ${step.title} — ĐANG THỰC HIỆN"
                        workflow.id in lockedWorkflowIds && index == nextStepIndex -> "⏳ ${index + 1}. ${step.title} — ĐANG CHUYỂN BƯỚC"
                        else -> "🔒 ${index + 1}. ${step.title} — CHỜ BƯỚC TRƯỚC"
                    }
                    line.addView(label(stateText, 13f, if (step.completed) Color.rgb(130, 220, 170) else Color.WHITE))
                    if (step.note.isNotBlank()) line.addView(label(step.note, 11f, Color.LTGRAY))
                    val refState = if (step.referenceText.isNotBlank() || step.referenceBrightness >= 0) "Đã lưu mẫu màn hình" else "Chưa có mẫu màn hình"
                    line.addView(label("Nhận diện: $refState", 10f, Color.rgb(180, 165, 220)))
                    line.addView(smallButton("GHI MẪU MÀN HÌNH") { pendingReferenceStep = step; chooseScreenshot(43) })
                    if (step.referenceText.isNotBlank() || step.referenceBrightness >= 0) {
                        line.addView(smallButton("ĐỐI CHIẾU ẢNH HIỆN TẠI") { pendingCompareStep = step; chooseScreenshot(44) })
                    }
                    if (isCurrent) line.addView(smallButton("XÁC NHẬN ĐÃ HOÀN THÀNH BƯỚC NÀY") { confirmWorkflowStep(workflow, index) })
                    val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    controls.addView(smallButton("Sửa") { editStep(workflow, index) })
                    controls.addView(smallButton("↑") { moveStep(workflow, index, -1) })
                    controls.addView(smallButton("↓") { moveStep(workflow, index, 1) })
                    controls.addView(smallButton("Xóa") { confirmDeleteStep(workflow, index) })
                    line.addView(controls)
                    card.addView(line)
                }
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(smallButton("Sửa") { editWorkflow(workflow) })
                actions.addView(smallButton("Nhân bản") { duplicateWorkflow(workflow) })
                actions.addView(smallButton("Đặt lại") { workflow.steps.forEach { it.completed = false }; saveWorkflows(); renderWorkflows() })
                actions.addView(smallButton("Xóa kịch bản") { confirmDeleteWorkflow(workflow) })
                card.addView(actions)
            }
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins(0, 4, 0, 4)
            workflowBox.addView(card, lp)
        }
    }


    private fun formatDelay(ms: Long): String {
        val seconds = ms / 1000.0
        return if (ms % 1000L == 0L) "${seconds.toInt()} giây" else "${"%.1f".format(java.util.Locale.US, seconds)} giây"
    }

    // Mỗi kịch bản có nhịp riêng; không làm thay đổi nhịp mặc định của kịch bản khác.
    private fun customizeWorkflow(workflow: Workflow) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 12, 28, 4)
        }
        val valueLabel = label("Thời gian chờ giữa hai bước: ${formatDelay(workflow.delayMs)}", 14f, Color.WHITE)
        panel.addView(valueLabel)
        val seek = SeekBar(this).apply {
            max = 59 // 0.5s đến 30s, bước 0.5s
            progress = ((workflow.delayMs.coerceIn(500L, 30000L) - 500L) / 500L).toInt()
        }
        panel.addView(seek)
        panel.addView(label("Kéo để chỉnh từ 0,5 đến 30 giây. Đây chỉ là thời gian chờ giao diện; ứng dụng không tự chạm trong game.", 12f, Color.LTGRAY))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                valueLabel.text = "Thời gian chờ giữa hai bước: ${formatDelay(500L + progress * 500L)}"
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        AlertDialog.Builder(this)
            .setTitle("Tùy chỉnh: ${workflow.name}")
            .setView(panel)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                workflow.delayMs = (500L + seek.progress * 500L).coerceIn(500L, 30000L)
                saveWorkflows()
                renderWorkflows()
                toast("Đã lưu nhịp riêng cho ${workflow.name}.")
            }
            .show()
    }

    private fun duplicateWorkflow(source: Workflow) {
        val copy = Workflow(
            id = java.util.UUID.randomUUID().toString(),
            name = "${source.name} - Bản sao",
            description = source.description,
            delayMs = source.delayMs,
            steps = source.steps.map { WorkflowStep(it.title, it.note, false) }.toMutableList()
        )
        workflows.add(copy)
        saveWorkflows()
        expandedWorkflowIds.add(copy.id)
        renderWorkflows()
        toast("Đã nhân bản kịch bản; tiến độ bản sao được đặt lại.")
    }

    private fun chooseWorkflowSpeed() {
        val labels = arrayOf("Nhanh — 0,5 giây", "Vừa — 1,5 giây", "Chậm — 3 giây")
        val delays = longArrayOf(500L, 1500L, 3000L)
        val selected = when (transitionDelayMs) { 500L -> 0; 3000L -> 2; else -> 1 }
        AlertDialog.Builder(this)
            .setTitle("Chọn nhịp chuyển bước")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                transitionDelayMs = delays[which]
                prefs.edit().putLong("workflow_transition_delay", transitionDelayMs).apply()
                speedButton.text = "NHỊP CHUYỂN BƯỚC: ${labels[which].uppercase()}"
                dialog.dismiss()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun confirmWorkflowStep(workflow: Workflow, index: Int) {
        val nextStepIndex = workflow.steps.indexOfFirst { !it.completed }
        if (workflow.id in lockedWorkflowIds || index != nextStepIndex) {
            toast("Chưa thể qua bước này. Hãy hoàn thành và xác nhận đúng thứ tự.")
            return
        }
        val step = workflow.steps[index]
        AlertDialog.Builder(this)
            .setTitle("Xác nhận hoàn thành")
            .setMessage("Bạn đã thực hiện xong bước này chưa?\n\n${step.title}\n\nChỉ khi xác nhận, ứng dụng mới mở bước tiếp theo.")
            .setNegativeButton("Chưa xong", null)
            .setPositiveButton("Đã hoàn thành") { _, _ ->
                step.completed = true
                saveWorkflows()
                lockedWorkflowIds.add(workflow.id)
                renderWorkflows()
                val waitMs = workflow.delayMs.coerceIn(500L, 30000L)
                toast("Đã ghi nhận. Đang chờ ${formatDelay(waitMs)} trước khi mở bước tiếp theo.")
                mainHandler.postDelayed({
                    lockedWorkflowIds.remove(workflow.id)
                    renderWorkflows()
                    if (workflow.steps.all { it.completed }) toast("Đã hoàn thành toàn bộ kịch bản: ${workflow.name}")
                }, waitMs)
            }
            .show()
    }

    private fun editStep(workflow: Workflow, index: Int) {
        val step = workflow.steps[index]
        val title = EditText(this).apply { setText(step.title) }
        val note = EditText(this).apply { setText(step.note); hint = "Ghi chú" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0); addView(title); addView(note) }
        AlertDialog.Builder(this).setTitle("Sửa bước").setView(box).setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                if (title.text.toString().trim().isNotBlank()) step.title = title.text.toString().trim()
                step.note = note.text.toString().trim(); saveWorkflows(); renderWorkflows()
            }.show()
    }

    private fun moveStep(workflow: Workflow, index: Int, offset: Int) {
        val target = index + offset
        if (target !in workflow.steps.indices) return
        val item = workflow.steps.removeAt(index); workflow.steps.add(target, item)
        saveWorkflows(); renderWorkflows()
    }

    private fun confirmDeleteStep(workflow: Workflow, index: Int) {
        AlertDialog.Builder(this).setMessage("Xóa bước '${workflow.steps[index].title}'?")
            .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ -> workflow.steps.removeAt(index); saveWorkflows(); renderWorkflows() }.show()
    }

    private fun confirmDeleteWorkflow(workflow: Workflow) {
        AlertDialog.Builder(this).setMessage("Xóa toàn bộ kịch bản '${workflow.name}'?")
            .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ -> workflows.remove(workflow); saveWorkflows(); renderWorkflows() }.show()
    }

    private fun saveWorkflows() {
        val array = JSONArray()
        workflows.forEach { w ->
            val obj = JSONObject().put("id", w.id).put("name", w.name).put("description", w.description).put("delayMs", w.delayMs)
            val steps = JSONArray()
            w.steps.forEach { step -> steps.put(JSONObject().put("title", step.title).put("note", step.note).put("completed", step.completed)
                .put("referenceText", step.referenceText).put("referenceBrightness", step.referenceBrightness)
                .put("referenceContrast", step.referenceContrast).put("referenceColors", step.referenceColors)) }
            obj.put("steps", steps); array.put(obj)
        }
        prefs.edit().putString("workflows", array.toString()).apply()
    }

    private fun restoreWorkflows() {
        val raw = prefs.getString("workflows", "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i); val w = Workflow(obj.optString("id"), obj.optString("name"), obj.optString("description"), obj.optLong("delayMs", 1500L).coerceIn(500L, 30000L))
                val steps = obj.optJSONArray("steps") ?: JSONArray()
                for (j in 0 until steps.length()) {
                    val st = steps.getJSONObject(j); w.steps.add(WorkflowStep(
                        st.optString("title"), st.optString("note"), st.optBoolean("completed"),
                        st.optString("referenceText"), st.optInt("referenceBrightness", -1),
                        st.optInt("referenceContrast", -1), st.optString("referenceColors")
                    ))
                }
                workflows.add(w)
            }
        } catch (_: Exception) { toast("Không đọc được dữ liệu kịch bản đã lưu.") }
    }

    private fun chooseScreenshot(requestCode: Int = 42) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, requestCode)
    }

    private fun analyzeScreenshot(uri: Uri, requestCode: Int = 42) {
        try {
            val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            if (bitmap == null) { toast("Không đọc được ảnh này."); return }
            toast("Đang phân tích ảnh...")
            val image = InputImage.fromBitmap(bitmap, 0)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    val text = result.text.trim().ifBlank { "Không nhận diện được chữ rõ ràng." }
                    val metrics = inspectImage(bitmap)
                    if (requestCode == 43) {
                        val step = pendingReferenceStep
                        if (step == null) { bitmap.recycle(); recognizer.close(); return@addOnSuccessListener }
                        step.referenceText = result.text.trim().take(1800)
                        step.referenceBrightness = metrics.brightness
                        step.referenceContrast = metrics.contrast
                        step.referenceColors = metrics.colors
                        saveWorkflows(); renderWorkflows()
                        toast("Đã lưu mẫu chữ, màu và độ sáng cho bước: ${step.title}")
                        pendingReferenceStep = null
                        recognizer.close(); bitmap.recycle(); return@addOnSuccessListener
                    }
                    if (requestCode == 44) {
                        val step = pendingCompareStep
                        if (step == null) { bitmap.recycle(); recognizer.close(); return@addOnSuccessListener }
                        val savedWords = step.referenceText.lowercase().split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
                        val currentWords = result.text.lowercase().split(Regex("\\s+")).filter { it.length >= 3 }.toSet()
                        val overlap = if (savedWords.isEmpty() || currentWords.isEmpty()) 0 else savedWords.intersect(currentWords).size * 100 / savedWords.size
                        val brightnessDiff = if (step.referenceBrightness < 0) -1 else kotlin.math.abs(metrics.brightness - step.referenceBrightness)
                        val colorMatch = step.referenceColors.isNotBlank() && step.referenceColors.split(", ").firstOrNull() == metrics.colors.split(", ").firstOrNull()
                        val confidence = when {
                            savedWords.isNotEmpty() && overlap >= 60 && brightnessDiff in 0..35 && colorMatch -> "TƯƠNG ĐỐI KHỚP"
                            (savedWords.isNotEmpty() && overlap >= 35) || (brightnessDiff in 0..20 && colorMatch) -> "KHỚP MỘT PHẦN — CẦN KIỂM TRA"
                            else -> "KHÔNG ĐỦ BẰNG CHỨNG — DỪNG"
                        }
                        AlertDialog.Builder(this).setTitle("Đối chiếu mẫu: $confidence")
                            .setMessage("Trùng chữ tham khảo: $overlap%\nChênh độ sáng: ${if (brightnessDiff < 0) "không có mẫu" else brightnessDiff}\nMàu chính tương đồng: ${if (colorMatch) "Có" else "Không"}\n\nĐây chỉ là đối chiếu hai ảnh tĩnh, không tự xác nhận hoàn thành và không tự thao tác trong game. Hãy kiểm tra bằng mắt trước khi xác nhận bước.")
                            .setPositiveButton("Đóng", null).show()
                        pendingCompareStep = null
                        recognizer.close(); bitmap.recycle(); return@addOnSuccessListener
                    }
                    val message = buildString {
                        append("CHỮ NHẬN DIỆN\n")
                        append(text.take(2200))
                        val lineCount = result.textBlocks.sumOf { block -> block.lines.size }
                        val textScore = when {
                            text == "Không nhận diện được chữ rõ ràng." -> "Thấp"
                            lineCount >= 4 && text.length >= 24 -> "Tương đối rõ"
                            text.length >= 8 -> "Trung bình"
                            else -> "Thấp"
                        }
                        append("\n\nPHÂN TÍCH HÌNH ẢNH\n")
                        append("Kích thước: ${bitmap.width} × ${bitmap.height}\n")
                        append("Độ sáng trung bình: ${metrics.brightness}/255 (${metrics.lightLabel})\n")
                        append("Độ tương phản ước lượng: ${metrics.contrast}/255\n")
                        append("Màu nổi bật: ${metrics.colors}\n")
                        append("Độ rõ OCR tham khảo: $textScore ($lineCount dòng)\n\n")
                        append("LƯU Ý: Đây là điểm tham khảo theo ảnh tĩnh, không phải xác suất đúng. Nếu chữ/màu/vị trí không khớp hoặc ảnh quá tối, hãy chụp lại và không xác nhận bước. Ứng dụng không tự chạm hoặc thao tác trong game.")
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Kết quả nhận diện")
                        .setMessage(message)
                        .setPositiveButton("Đóng", null)
                        .show()
                    recognizer.close()
                    bitmap.recycle()
                }
                .addOnFailureListener { error ->
                    recognizer.close()
                    bitmap.recycle()
                    toast("Nhận diện thất bại: ${error.localizedMessage ?: "lỗi không xác định"}")
                }
        } catch (e: Exception) {
            toast("Không thể phân tích ảnh: ${e.localizedMessage ?: "lỗi đọc ảnh"}")
        }
    }

    private data class ImageMetrics(
        val brightness: Int,
        val contrast: Int,
        val colors: String,
        val lightLabel: String
    )

    // Lấy mẫu có giới hạn để tránh xử lý quá nặng trên điện thoại cấu hình phổ thông.
    private fun inspectImage(bitmap: Bitmap): ImageMetrics {
        val stepX = (bitmap.width / 64).coerceAtLeast(1)
        val stepY = (bitmap.height / 64).coerceAtLeast(1)
        var brightnessTotal = 0L
        var brightnessSquaredTotal = 0.0
        var samples = 0L
        val buckets = mutableMapOf<String, Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val luminance = 0.299 * r + 0.587 * g + 0.114 * b
                brightnessTotal += luminance.toInt()
                brightnessSquaredTotal += luminance * luminance
                samples++

                val colorName = when {
                    maxOf(r, g, b) - minOf(r, g, b) < 28 && (r + g + b) / 3 < 70 -> "Đen/xám tối"
                    maxOf(r, g, b) - minOf(r, g, b) < 28 && (r + g + b) / 3 > 185 -> "Trắng/xám sáng"
                    r > g * 1.25 && r > b * 1.2 -> "Đỏ/cam"
                    g > r * 1.2 && g > b * 1.1 -> "Xanh lá"
                    b > r * 1.15 && b > g * 1.08 -> "Xanh dương"
                    r > 150 && b > 130 && g < 150 -> "Tím/hồng"
                    else -> "Khác"
                }
                buckets[colorName] = (buckets[colorName] ?: 0) + 1
                x += stepX
            }
            y += stepY
        }
        if (samples == 0L) return ImageMetrics(0, 0, "Không xác định", "Không xác định")
        val average = brightnessTotal.toDouble() / samples
        val variance = (brightnessSquaredTotal / samples) - (average * average)
        val brightness = average.toInt().coerceIn(0, 255)
        val contrast = kotlin.math.sqrt(variance.coerceAtLeast(0.0)).toInt().coerceIn(0, 255)
        val lightLabel = when {
            brightness < 55 -> "Rất tối"
            brightness < 100 -> "Tối"
            brightness < 180 -> "Trung tính"
            else -> "Sáng"
        }
        val colors = buckets.entries.sortedByDescending { it.value }.take(3).joinToString(", ") {
            val percent = (it.value * 100.0 / samples).toInt()
            "${it.key} $percent%"
        }
        return ImageMetrics(brightness, contrast, colors, lightLabel)
    }

    private fun chooseFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
        }
        startActivityForResult(intent, 41)
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri: Uri = data?.data ?: return
        if (requestCode == 42 || requestCode == 43 || requestCode == 44) { analyzeScreenshot(uri, requestCode); return }
        if (requestCode != 41) return
        try {
            val text = contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            } ?: ""
            importText(text)
        } catch (e: Exception) {
            toast("Không đọc được file TXT: ${e.message}")
        }
    }

    private fun importText(text: String) {
        val known = accounts.map { it.username.lowercase() }.toMutableSet()
        var added = 0
        var invalid = 0
        var duplicate = 0
        text.lineSequence().forEach { raw ->
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isBlank()) return@forEach
            val cut = line.indexOf('|')
            if (cut <= 0 || cut == line.lastIndex) { invalid++; return@forEach }
            val user = line.substring(0, cut).trim()
            val pass = line.substring(cut + 1).trim()
            if (user.isBlank() || pass.isBlank()) { invalid++; return@forEach }
            if (!known.add(user.lowercase())) {
                val existing = accounts.firstOrNull { it.username.equals(user, ignoreCase = true) }
                if (existing != null && existing.password.isBlank()) existing.password = pass
                duplicate++
                return@forEach
            }
            accounts.add(AccountRow(user, pass))
            added++
        }
        render()
        toast("Thêm $added • Trùng $duplicate • Dòng lỗi $invalid")
    }

    private fun render() {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        val done = accounts.count { it.status == "Hoàn thành" }
        val errors = accounts.count { it.status == "Có lỗi" }
        summary.text = "${accounts.size} tài khoản  •  ${accounts.size - done - errors} chờ  •  $done xong  •  $errors lỗi"
        accounts.forEachIndexed { index, row ->
            val expanded = row.username in expandedAccountNames
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(10, 8, 10, 8)
                setBackgroundColor(Color.rgb(25, 29, 49))
            }
            val selected = prefs.getString("selected_user", null) == row.username
            val header = smallButton((if (expanded) "▼  " else "▶  ") + "${index + 1}. ${row.username}" + if (selected) "  •  ĐANG CHỌN" else "  •  ${row.status}") {
                if (expanded) expandedAccountNames.remove(row.username) else expandedAccountNames.add(row.username)
                render()
            }
            header.textSize = 13f
            card.addView(header)
            if (expanded) {
                card.addView(label("Trạng thái: ${row.status}", 11f, Color.rgb(195, 183, 230)))
                card.addView(smallButton("Chọn tài khoản này") {
                    prefs.edit().putString("selected_user", row.username).apply()
                    render()
                })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(smallButton("Sao chép TK") { copy(row.username, "Tài khoản") })
                actions.addView(smallButton("Sao chép MK") {
                    if (row.password.isBlank()) toast("Hãy nhập lại file TXT để nạp mật khẩu vào bộ nhớ tạm.")
                    else copy(row.password, "Mật khẩu")
                })
                card.addView(actions)
                val statuses = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                statuses.addView(smallButton("Xong") {
                    row.status = "Hoàn thành"; saveStatuses()
                    if (accountMode == "TỰ ĐỘNG") {
                        val next = accounts.firstOrNull { it.status == "Chưa xử lý" && it.password.isNotBlank() }
                        if (next != null) {
                            prefs.edit().putString("selected_user", next.username).apply()
                            copy(next.username, "Tài khoản")
                            toast("Đã xác nhận tài khoản hiện tại hoàn thành; đã chuyển hàng chờ sang ${next.username}. Bạn tự thực hiện đăng nhập tài khoản kế tiếp.")
                        } else toast("Đã hoàn thành tài khoản. Không còn tài khoản chờ có mật khẩu.")
                    }
                    render()
                })
                statuses.addView(smallButton("Lỗi") { row.status = "Có lỗi"; saveStatuses(); render() })
                statuses.addView(smallButton("Đặt lại") { row.status = "Chưa xử lý"; saveStatuses(); render() })
                card.addView(statuses)
            }
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins(0, 3, 0, 3)
            listBox.addView(card, lp)
        }
    }

    private fun smallButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 10f
        minHeight = 36
        isAllCaps = false
        setOnClickListener { action() }
        val lp = LinearLayout.LayoutParams(0, -2, 1f)
        lp.setMargins(3, 4, 3, 4)
        layoutParams = lp
    }

    private fun copy(value: String, label: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("Đã sao chép $label. Hãy tự dán vào game.")
    }

    private fun toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            toast("Hãy cấp quyền hiển thị trên ứng dụng khác, sau đó quay lại bật cửa sổ nổi.")
            return
        }
        val running = OverlayService.isRunning
        if (running) stopService(Intent(this, OverlayService::class.java))
        else startService(Intent(this, OverlayService::class.java))
        toast(if (running) "Đã tắt cửa sổ nổi." else "Đã bật cửa sổ nổi.")
    }

    private fun selectNextPending() {
        val next = accounts.firstOrNull { it.status == "Chưa xử lý" && it.password.isNotBlank() }
        if (next == null) {
            toast("Không còn tài khoản chưa xử lý có mật khẩu. Hãy nhập lại file TXT nếu vừa mở lại ứng dụng.")
            return
        }
        prefs.edit().putString("selected_user", next.username).apply()
        copy(next.username, "Tài khoản")
        render()
        toast(if (accountMode == "TỰ ĐỘNG") "Đã chuyển hàng chờ sang ${next.username}. Bạn tự đăng nhập trong game." else "Đã chọn ${next.username}. Sao chép mật khẩu rồi tự đăng nhập.")
    }

    private fun saveStatuses() {
        prefs.edit()
            .putString("users", accounts.joinToString("\n") { it.username })
            .putString("statuses", accounts.joinToString("\n") { it.status })
            .apply()
    }

    private fun restoreStatuses() {
        // Only usernames and statuses are persisted. Passwords intentionally remain in memory.
        val users = prefs.getString("users", "") ?: ""
        val statuses = prefs.getString("statuses", "") ?: ""
        if (users.isBlank()) return
        val statusList = statuses.split("\n")
        users.split("\n").forEachIndexed { i, user ->
            if (user.isNotBlank()) accounts.add(AccountRow(user, "", statusList.getOrNull(i) ?: "Chưa xử lý"))
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
