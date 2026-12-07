package com.nimaa.hidara.ui.account

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.Mark
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.Figtree
import com.nimaa.hidara.ui.theme.Motion
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Step { Intro, SignUp, SignIn, Recover, Code }

private val Headline = TextStyle(fontFamily = Figtree, fontWeight = FontWeight(800), fontSize = 34.sp, lineHeight = 37.sp, letterSpacing = (-0.03).em)

/**
 * Create an account, sign in, or carry on without one. Shown once after an install
 * or an update, and again from Settings. Every way out leads on: nothing here is a wall.
 */
@Composable
fun AccountFlow(onDone: () -> Unit) {
    val graph = LocalContext.current.graph
    var step by rememberSaveable { mutableStateOf(Step.Intro) }
    var back by remember { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var email by rememberSaveable { mutableStateOf("") }

    fun go(to: Step, backwards: Boolean = false) {
        back = backwards
        step = to
    }

    fun finish() {
        graph.cloud.markOffered()
        graph.sync.now()
        onDone()
    }

    BackHandler {
        when (step) {
            Step.Intro -> { graph.cloud.markOffered(); onDone() }
            Step.SignUp, Step.SignIn -> go(Step.Intro, backwards = true)
            Step.Recover -> go(Step.SignIn, backwards = true)
            Step.Code -> Unit // the code has to be seen first
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(hidara.bg0)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val sign = if (back) -1 else 1
                (slideInHorizontally(tween(Motion.LONG, easing = Motion.sheet)) { it / 3 * sign } + fadeIn(tween(Motion.LONG))) togetherWith
                    (slideOutHorizontally(tween(Motion.LONG, easing = Motion.sheet)) { -it / 5 * sign } + fadeOut(tween(Motion.MEDIUM)))
            },
            label = "account step",
        ) { s ->
            when (s) {
                Step.Intro -> Intro(
                    onCreate = { go(Step.SignUp) },
                    onSignIn = { go(Step.SignIn) },
                    onSkip = { graph.cloud.markOffered(); onDone() },
                )
                Step.SignUp -> SignUp(
                    onBack = { go(Step.Intro, backwards = true) },
                    onSwitch = { go(Step.SignIn) },
                    onCreated = { given, recovery -> email = given; code = recovery; go(Step.Code) },
                )
                Step.SignIn -> SignIn(
                    start = email,
                    onBack = { go(Step.Intro, backwards = true) },
                    onSwitch = { go(Step.SignUp, backwards = true) },
                    onForgot = { given -> email = given; go(Step.Recover) },
                    onSignedIn = ::finish,
                )
                Step.Recover -> Recover(
                    start = email,
                    onBack = { go(Step.SignIn, backwards = true) },
                    onRecovered = { recovery -> code = recovery; go(Step.Code) },
                )
                Step.Code -> RecoveryCode(code.orEmpty(), onContinue = ::finish)
            }
        }
    }
}

// ------------------------------------------------------------------ intro

@Composable
private fun Intro(onCreate: () -> Unit, onSignIn: () -> Unit, onSkip: () -> Unit) {
    val glow by rememberInfiniteTransition(label = "glow").animateFloat(
        0.82f, 1f, infiniteRepeatable(tween(3_200), RepeatMode.Reverse), label = "breath",
    )
    val enter = remember { List(6) { Animatable(0f) } }
    LaunchedEffect(Unit) {
        enter.forEachIndexed { i, a ->
            launch {
                delay(80L + i * 90L)
                a.animateTo(1f, tween(Motion.LONG + 120, easing = Motion.easeOut))
            }
        }
    }
    fun Modifier.rise(i: Int) = graphicsLayer {
        alpha = enter[i].value
        translationY = (1f - enter[i].value) * 28.dp.toPx()
    }
    val accent = hidara.accent
    Column(Modifier.fillMaxSize().padding(horizontal = PageGutter)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(230.dp).graphicsLayer { scaleX = glow; scaleY = glow; alpha = enter[0].value }
                    .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.34f), Color.Transparent)), CircleShape),
            )
            Box(Modifier.graphicsLayer { alpha = enter[0].value; scaleX = 0.8f + 0.2f * enter[0].value; scaleY = 0.8f + 0.2f * enter[0].value }) {
                Mark(size = 92.dp)
            }
        }
        Text(stringResource(R.string.acc_intro_title), style = Headline, color = hidara.fg0, modifier = Modifier.rise(1))
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.acc_intro_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1, modifier = Modifier.rise(2))
        Spacer(Modifier.height(22.dp))
        Perk(R.drawable.ph_chart_bar_fill, R.string.acc_perk_history, R.string.acc_perk_history_body, Modifier.rise(3))
        Perk(R.drawable.ph_heart_fill, R.string.acc_perk_library, R.string.acc_perk_library_body, Modifier.rise(4))
        Perk(R.drawable.ph_users_three_fill, R.string.acc_perk_profile, R.string.acc_perk_profile_body, Modifier.rise(5))
        Spacer(Modifier.height(26.dp))
        FormButton(stringResource(R.string.acc_create), onClick = onCreate)
        Spacer(Modifier.height(10.dp))
        QuietButton(stringResource(R.string.acc_sign_in), onSignIn)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.acc_not_now), style = MaterialTheme.typography.labelLarge, color = hidara.fg2, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().bounceClick(scale = 0.97f, onClick = onSkip).padding(vertical = 14.dp),
        )
    }
}

@Composable
private fun Perk(icon: Int, title: Int, body: Int, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(hidara.bg1), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = hidara.accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = hidara.fg0)
            Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
        }
    }
}

// ------------------------------------------------------------------ forms

@Composable
private fun FormPage(
    title: String,
    body: String,
    onBack: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = PageGutter)) {
        Spacer(Modifier.height(8.dp))
        if (onBack != null) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(hidara.bg1).bounceClick(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ph_caret_left), stringResource(R.string.acc_back), tint = hidara.fg0, modifier = Modifier.size(20.dp)) }
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = Headline, color = hidara.fg0)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
        Spacer(Modifier.height(26.dp))
        content()
        Spacer(Modifier.height(28.dp))
    }
}

/** What went wrong, in words, sliding in under the fields. */
@Composable
private fun Problem(text: String?) {
    AnimatedVisibility(text != null, enter = expandVertically(tween(Motion.MEDIUM)) + fadeIn(tween(Motion.MEDIUM)), exit = shrinkVertically(tween(Motion.MEDIUM)) + fadeOut(tween(Motion.SHORT))) {
        var shown by remember { mutableStateOf(text.orEmpty()) }
        if (text != null) shown = text
        Row(
            Modifier.padding(top = 4.dp, bottom = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hidara.danger.copy(alpha = 0.14f)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ph_warning_circle), null, tint = hidara.danger, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(shown, style = MaterialTheme.typography.bodySmall, color = hidara.fg0)
        }
    }
}

@Composable
private fun SignUp(onBack: () -> Unit, onSwitch: () -> Unit, onCreated: (String, String) -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var shake by remember { mutableIntStateOf(0) }
    val offline = stringResource(R.string.acc_offline)
    val ready = name.isNotBlank() && email.contains('@') && password.length >= 8

    fun submit() {
        if (!ready || busy) return
        focus.clearFocus()
        busy = true
        problem = null
        scope.launch {
            try {
                val code = graph.cloud.signUp(email, password, name)
                onCreated(email, code.orEmpty())
            } catch (e: CloudException) {
                problem = e.message; shake++
            } catch (e: Exception) {
                problem = offline; shake++
            } finally {
                busy = false
            }
        }
    }

    FormPage(stringResource(R.string.acc_signup_title), stringResource(R.string.acc_signup_body), onBack) {
        Field(name, { name = it; problem = null }, stringResource(R.string.acc_name), R.drawable.ph_user_circle, imeAction = ImeAction.Next, capitalize = true)
        Spacer(Modifier.height(14.dp))
        Field(email, { email = it; problem = null }, stringResource(R.string.acc_email), R.drawable.ph_envelope_simple, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
        Spacer(Modifier.height(14.dp))
        Field(password, { password = it; problem = null }, stringResource(R.string.acc_password), R.drawable.ph_lock_simple, password = true, imeAction = ImeAction.Done, onAction = ::submit, hint = stringResource(R.string.acc_password_hint))
        Spacer(Modifier.height(18.dp))
        Problem(problem)
        FormButton(stringResource(R.string.acc_create), busy = busy, enabled = ready, shake = shake, onClick = ::submit)
        Spacer(Modifier.height(10.dp))
        QuietButton(stringResource(R.string.acc_have_account), onSwitch)
        Spacer(Modifier.height(14.dp))
        com.nimaa.hidara.ui.settings.LegalLinks(stringResource(R.string.legal_agree))
    }
}

@Composable
private fun SignIn(start: String, onBack: () -> Unit, onSwitch: () -> Unit, onForgot: (String) -> Unit, onSignedIn: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var email by rememberSaveable { mutableStateOf(start) }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var shake by remember { mutableIntStateOf(0) }
    val offline = stringResource(R.string.acc_offline)
    val ready = email.contains('@') && password.isNotEmpty()

    fun submit() {
        if (!ready || busy) return
        focus.clearFocus()
        busy = true
        problem = null
        scope.launch {
            try {
                graph.cloud.signIn(email, password)
                onSignedIn()
            } catch (e: CloudException) {
                problem = e.message; shake++
            } catch (e: Exception) {
                problem = offline; shake++
            } finally {
                busy = false
            }
        }
    }

    FormPage(stringResource(R.string.acc_signin_title), stringResource(R.string.acc_signin_body), onBack) {
        Field(email, { email = it; problem = null }, stringResource(R.string.acc_email), R.drawable.ph_envelope_simple, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
        Spacer(Modifier.height(14.dp))
        Field(password, { password = it; problem = null }, stringResource(R.string.acc_password), R.drawable.ph_lock_simple, password = true, imeAction = ImeAction.Done, onAction = ::submit)
        Text(
            stringResource(R.string.acc_forgot), style = MaterialTheme.typography.labelLarge, color = hidara.accent,
            modifier = Modifier.padding(top = 12.dp, bottom = 14.dp).bounceClick(scale = 0.96f) { onForgot(email) },
        )
        Problem(problem)
        FormButton(stringResource(R.string.acc_sign_in), busy = busy, enabled = ready, shake = shake, onClick = ::submit)
        Spacer(Modifier.height(10.dp))
        QuietButton(stringResource(R.string.acc_no_account), onSwitch)
    }
}

@Composable
private fun Recover(start: String, onBack: () -> Unit, onRecovered: (String) -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var email by rememberSaveable { mutableStateOf(start) }
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var shake by remember { mutableIntStateOf(0) }
    val offline = stringResource(R.string.acc_offline)
    val ready = email.contains('@') && code.length >= 10 && password.length >= 8

    fun submit() {
        if (!ready || busy) return
        focus.clearFocus()
        busy = true
        problem = null
        scope.launch {
            try {
                onRecovered(graph.cloud.recover(email, code, password).orEmpty())
            } catch (e: CloudException) {
                problem = e.message; shake++
            } catch (e: Exception) {
                problem = offline; shake++
            } finally {
                busy = false
            }
        }
    }

    FormPage(stringResource(R.string.acc_recover_title), stringResource(R.string.acc_recover_body), onBack) {
        Field(email, { email = it; problem = null }, stringResource(R.string.acc_email), R.drawable.ph_envelope_simple, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
        Spacer(Modifier.height(14.dp))
        Field(code, { code = it.uppercase(); problem = null }, stringResource(R.string.acc_code), R.drawable.ph_key, imeAction = ImeAction.Next, mono = true)
        Spacer(Modifier.height(14.dp))
        Field(password, { password = it; problem = null }, stringResource(R.string.acc_password_new), R.drawable.ph_lock_simple, password = true, imeAction = ImeAction.Done, onAction = ::submit, hint = stringResource(R.string.acc_password_hint))
        Spacer(Modifier.height(18.dp))
        Problem(problem)
        FormButton(stringResource(R.string.acc_recover_action), busy = busy, enabled = ready, shake = shake, onClick = ::submit)
    }
}

/** The one place the recovery code is ever shown: copy it, and say it's safe before going on. */
@Composable
private fun RecoveryCode(code: String, onContinue: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var saved by rememberSaveable { mutableStateOf(false) }
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(Motion.LONG + 200, easing = Motion.easeOut)) }
    FormPage(stringResource(R.string.acc_code_title), stringResource(R.string.acc_code_body), onBack = null) {
        Box(
            Modifier.fillMaxWidth().graphicsLayer { alpha = rise.value; scaleX = 0.94f + 0.06f * rise.value; scaleY = 0.94f + 0.06f * rise.value }
                .clip(RoundedCornerShape(18.dp)).background(hidara.bg1).border(1.dp, hidara.accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                .padding(vertical = 26.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                code, style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 0.04.em),
                color = hidara.fg0, textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))
        QuietButton(stringResource(if (copied) R.string.acc_copied else R.string.acc_copy), onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("hidara recovery code", code))
            copied = true
        })
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bounceClick(scale = 0.98f) { saved = !saved }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (saved) hidara.accent else hidara.bg2),
                contentAlignment = Alignment.Center,
            ) { if (saved) Icon(painterResource(R.drawable.ph_check), null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.acc_saved), style = MaterialTheme.typography.bodyMedium, color = hidara.fg0)
        }
        Spacer(Modifier.height(18.dp))
        FormButton(stringResource(R.string.acc_continue), enabled = saved, onClick = onContinue)
    }
}

// ------------------------------------------------------------------ pieces

@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    icon: Int,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onAction: () -> Unit = {},
    hint: String? = null,
    capitalize: Boolean = false,
    mono: Boolean = false,
    singleLine: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val line by animateColorAsState(if (focused) hidara.accent else Color.Transparent, tween(Motion.MEDIUM), label = "field line")
    val bring = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (focused) hidara.fg0 else hidara.fg2, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Row(
            Modifier.fillMaxWidth().bringIntoViewRequester(bring).clip(RoundedCornerShape(14.dp)).background(hidara.bg1).border(1.5.dp, line, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), null, tint = if (focused) hidara.accent else hidara.fg2, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && hint != null) Text(hint, style = MaterialTheme.typography.bodyLarge, color = hidara.fg3)
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    singleLine = singleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = hidara.fg0, fontFamily = if (mono) FontFamily.Monospace else MaterialTheme.typography.bodyLarge.fontFamily),
                    cursorBrush = SolidColor(hidara.accent),
                    visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (password) KeyboardType.Password else keyboardType,
                        imeAction = imeAction,
                        autoCorrectEnabled = false,
                        capitalization = if (capitalize) androidx.compose.ui.text.input.KeyboardCapitalization.Words else androidx.compose.ui.text.input.KeyboardCapitalization.None,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onAction() }, onGo = { onAction() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) scope.launch { delay(250); bring.bringIntoView() }
                    },
                )
            }
            if (password) {
                Icon(
                    painterResource(if (visible) R.drawable.ph_eye_slash else R.drawable.ph_eye),
                    stringResource(R.string.acc_show_password), tint = hidara.fg2,
                    modifier = Modifier.size(34.dp).clip(CircleShape).bounceClick(scale = 0.85f) { visible = !visible }.padding(7.dp),
                )
            }
        }
    }
}

/** The main button of a form: the label, or a small spinner while it works, with a shake when it fails. */
@Composable
internal fun FormButton(text: String, modifier: Modifier = Modifier, busy: Boolean = false, enabled: Boolean = true, shake: Int = 0, onClick: () -> Unit) {
    val x = remember { Animatable(0f) }
    LaunchedEffect(shake) {
        if (shake > 0) {
            repeat(3) {
                x.animateTo(9f, tween(45))
                x.animateTo(-9f, tween(45))
            }
            x.animateTo(0f, tween(45))
        }
    }
    val fill by animateColorAsState(if (enabled) hidara.fg0 else hidara.bg2, tween(Motion.MEDIUM), label = "button fill")
    Box(
        modifier.fillMaxWidth().graphicsLayer { translationX = x.value.dp.toPx() }
            .clip(CircleShape).background(fill)
            .bounceClick(enabled = enabled && !busy, scale = 0.97f, onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(busy, animationSpec = tween(Motion.MEDIUM), label = "button content") { working ->
            if (working) CircularProgressIndicator(Modifier.size(20.dp), color = hidara.bg0, strokeWidth = 2.5.dp)
            else Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) hidara.bg0 else hidara.fg3)
        }
    }
}

/** The second button: a quiet fill, for the other way through. */
@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().clip(CircleShape).background(hidara.bg1).bounceClick(scale = 0.97f, onClick = onClick).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = hidara.fg0) }
}
