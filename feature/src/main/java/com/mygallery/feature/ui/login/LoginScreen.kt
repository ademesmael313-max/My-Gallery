package com.mygallery.feature.ui.login

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.R
import com.mygallery.feature.ui.detail.rememberAnimationsEnabled

private val LoginCardShape = RoundedCornerShape(24.dp)
private val LoginDigitShape = RoundedCornerShape(14.dp)
private val LoginButtonSize = 64.dp

@Composable
fun LoginScreen(viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val animationsEnabled = rememberAnimationsEnabled()
    val compact = LocalConfiguration.current.fontScale > 1.3f
    val closed = state.tdlib.status == TdlibStatus.CLOSED
    val success = state.tdlib.status == TdlibStatus.READY
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    val stepDistance = with(density) { 30.dp.roundToPx() }

    LaunchedEffect(state.errorRevision) {
        if (state.errorMessage != null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    LaunchedEffect(state.errorRevision, state.errorMessage, animationsEnabled) {
        if (state.errorMessage == null || !animationsEnabled) {
            shake.snapTo(0f)
            return@LaunchedEffect
        }
        val positive = with(density) { 6.dp.toPx() }
        val negative = with(density) { (-4).dp.toPx() }
        val smallPositive = with(density) { 2.dp.toPx() }
        shake.animateTo(positive, tween(durationMillis = 45))
        shake.animateTo(negative, tween(durationMillis = 65))
        shake.animateTo(smallPositive, tween(durationMillis = 65))
        shake.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy))
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = 20.dp,
                        vertical = if (compact) 16.dp else 24.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp),
            ) {
                LoginHero(
                    success = success,
                    animationsEnabled = animationsEnabled,
                    compact = compact,
                )

                if (closed) {
                    LoginClosedContent(
                        errorMessage = state.errorMessage,
                        animationsEnabled = animationsEnabled,
                        onRestart = viewModel::restart,
                    )
                } else {
                    LoginHeader(step = state.step, compact = compact)
                    LoginProgressBar(
                        currentStep = state.step,
                        showPassword = state.step == LoginStep.PASSWORD ||
                            state.tdlib.status == TdlibStatus.WAITING_FOR_PASSWORD,
                    )

                    // Every target has one Column root. In particular, do not put a text field
                    // and a button directly in separate AnimatedContent children: they would
                    // occupy the same space while the transition is running.
                    AnimatedContent(
                        targetState = state.step,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationX = shake.value }
                            .animateContentSize(
                                animationSpec = if (animationsEnabled) {
                                    spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMedium,
                                    )
                                } else {
                                    snap()
                                },
                            ),
                        transitionSpec = {
                            val forward = targetState.ordinal >= initialState.ordinal
                            if (!animationsEnabled) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                (
                                    slideInHorizontally(
                                        animationSpec = tween(durationMillis = 220),
                                        initialOffsetX = {
                                            if (forward) stepDistance else -stepDistance
                                        },
                                    ) + fadeIn(animationSpec = tween(durationMillis = 220))
                                    ) togetherWith (
                                    slideOutHorizontally(
                                        animationSpec = tween(durationMillis = 220),
                                        targetOffsetX = {
                                            if (forward) -stepDistance else stepDistance
                                        },
                                    ) + fadeOut(animationSpec = tween(durationMillis = 220))
                                    )
                            }
                        },
                        contentKey = { it },
                        label = "Login step",
                    ) { step ->
                        LoginStepContent(
                            step = step,
                            state = state,
                            animationsEnabled = animationsEnabled,
                            onPhoneNumberChange = viewModel::onPhoneNumberChange,
                            onCodeChange = viewModel::onCodeChange,
                            onPasswordChange = viewModel::onPasswordChange,
                            onSubmitPhone = viewModel::submitPhoneNumber,
                            onSubmitCode = viewModel::submitAuthenticationCode,
                            onSubmitPassword = viewModel::submitPassword,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginHero(
    success: Boolean,
    animationsEnabled: Boolean,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val floatDistance = with(density) { 6.dp.toPx() }
    val float = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "Login hero")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = floatDistance,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800),
                repeatMode = RepeatMode.Reverse,
            ),
        ).value
    } else {
        0f
    }
    val iconScale by animateFloatAsState(
        targetValue = if (success) 1.55f else 1f,
        animationSpec = if (animationsEnabled) {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            )
        } else {
            snap()
        },
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (success) 0f else 1f,
        animationSpec = if (animationsEnabled) tween(durationMillis = 360) else snap(),
    )

    val iconDescription = stringResource(
        if (success) R.string.login_success else R.string.login_app_icon_description,
    )
    Box(
        modifier = modifier
            .size(if (compact) 112.dp else 176.dp)
            .semantics { contentDescription = iconDescription },
    ) {
        PhotoTile(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(
                    x = if (compact) (-34).dp else (-58).dp,
                    y = if (compact) (-24).dp else (-42).dp,
                )
                .graphicsLayer {
                    rotationZ = -14f
                    translationY = -float
                },
            colors = listOf(
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.tertiaryContainer,
            ),
        )
        PhotoTile(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(
                    x = if (compact) 34.dp else 58.dp,
                    y = if (compact) (-20).dp else (-34).dp,
                )
                .graphicsLayer {
                    rotationZ = 12f
                    translationY = float * 0.7f
                },
            colors = listOf(
                MaterialTheme.colorScheme.tertiaryContainer,
                MaterialTheme.colorScheme.primaryContainer,
            ),
        )
        PhotoTile(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(
                    x = if (compact) (-30).dp else (-50).dp,
                    y = if (compact) 28.dp else 48.dp,
                )
                .graphicsLayer {
                    rotationZ = 8f
                    translationY = float * 0.5f
                },
            colors = listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.secondaryContainer,
            ),
        )

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(if (compact) 56.dp else 88.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                    alpha = iconAlpha
                }
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                    ),
                    shape = CircleShape,
                )
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_my_gallery_login),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 36.dp else 56.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun PhotoTile(
    colors: List<Color>,
    modifier: Modifier = Modifier,
) {
    val compact = LocalConfiguration.current.fontScale > 1.3f
    Box(
        modifier = modifier
            .size(if (compact) 30.dp else 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.linearGradient(colors))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Photo,
            contentDescription = null,
            modifier = Modifier.size(if (compact) 18.dp else 24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoginHeader(
    step: LoginStep,
    compact: Boolean = false,
) {
    val title = when (step) {
        LoginStep.PHONE -> R.string.login_title
        LoginStep.CODE -> R.string.login_code_title
        LoginStep.PASSWORD -> R.string.login_password_title
    }
    val subtitle = when (step) {
        LoginStep.PHONE -> R.string.login_phone_subtitle
        LoginStep.CODE -> R.string.login_code_message
        LoginStep.PASSWORD -> R.string.login_password_subtitle
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
    ) {
        Text(
            text = stringResource(title),
            style = if (compact) MaterialTheme.typography.headlineSmall
            else MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(subtitle),
            style = if (compact) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun LoginProgressBar(
    currentStep: LoginStep,
    showPassword: Boolean,
) {
    val items = buildList {
        add(LoginProgressItem(LoginStep.PHONE, stringResource(R.string.login_progress_phone)))
        add(LoginProgressItem(LoginStep.CODE, stringResource(R.string.login_progress_code)))
        if (showPassword) {
            add(LoginProgressItem(LoginStep.PASSWORD, stringResource(R.string.login_progress_password)))
        }
    }
    val description = stringResource(R.string.login_progress_description)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val active = item.step.ordinal <= currentStep.ordinal
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                )
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private data class LoginProgressItem(
    val step: LoginStep,
    val label: String,
)

@Composable
private fun LoginStepContent(
    step: LoginStep,
    state: LoginUiState,
    animationsEnabled: Boolean,
    onPhoneNumberChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmitPhone: () -> Unit,
    onSubmitCode: () -> Unit,
    onSubmitPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val connecting = state.tdlib.status == TdlibStatus.AUTHENTICATING ||
        state.tdlib.status == TdlibStatus.STARTING ||
        state.tdlib.status == TdlibStatus.WAITING_FOR_PARAMETERS
    val busy = state.isSubmitting || connecting
    val hasError = state.errorMessage != null
    val statusMessage = if (connecting) {
        stringResource(
            if (step == LoginStep.PHONE) R.string.login_connecting else R.string.login_working,
        )
    } else {
        null
    }
    val buttonState = when {
        state.tdlib.status == TdlibStatus.READY -> LoginButtonState.SUCCESS
        busy -> LoginButtonState.LOADING
        else -> LoginButtonState.IDLE
    }
    val canSubmit = !busy && (
        when (step) {
            LoginStep.PHONE -> state.phoneNumber.isNotBlank()
            LoginStep.CODE -> state.codeLength?.let { state.code.length == it }
                ?: state.code.isNotBlank()
            LoginStep.PASSWORD -> state.password.isNotEmpty()
        }
        )
    val onSubmit = when (step) {
        LoginStep.PHONE -> onSubmitPhone
        LoginStep.CODE -> onSubmitCode
        LoginStep.PASSWORD -> onSubmitPassword
    }
    val actionLabel = stringResource(
        when (step) {
            LoginStep.PHONE -> R.string.login_continue
            LoginStep.CODE -> R.string.login_verify
            LoginStep.PASSWORD -> R.string.login_verify_password
        },
    )

    // This is the single root for each AnimatedContent target; see the note at the call site.
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (step) {
            LoginStep.PHONE -> LoginPhoneInput(
                phoneNumber = state.phoneNumber,
                enabled = !busy,
                hasError = hasError,
                errorMessage = state.errorMessage,
                statusMessage = statusMessage,
                animationsEnabled = animationsEnabled,
                onValueChange = onPhoneNumberChange,
                onDone = { if (canSubmit) onSubmit() },
            )
            LoginStep.CODE -> LoginCodeInput(
                code = state.code,
                codeLength = state.codeLength,
                enabled = !busy,
                hasError = hasError,
                errorMessage = state.errorMessage,
                statusMessage = statusMessage,
                animationsEnabled = animationsEnabled,
                onValueChange = onCodeChange,
                onDone = { if (canSubmit) onSubmit() },
            )
            LoginStep.PASSWORD -> LoginPasswordInput(
                password = state.password,
                enabled = !busy,
                hasError = hasError,
                errorMessage = state.errorMessage,
                statusMessage = statusMessage,
                animationsEnabled = animationsEnabled,
                onValueChange = onPasswordChange,
                onDone = { if (canSubmit) onSubmit() },
            )
        }
        LoginActionButton(
            actionLabel = actionLabel,
            buttonState = buttonState,
            canSubmit = canSubmit,
            animationsEnabled = animationsEnabled,
            onClick = onSubmit,
        )
    }
}

@Composable
private fun LoginPhoneInput(
    phoneNumber: String,
    enabled: Boolean,
    hasError: Boolean,
    errorMessage: String?,
    statusMessage: String?,
    animationsEnabled: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    LoginInputCard(
        hasError = hasError,
        errorMessage = errorMessage,
        statusMessage = statusMessage,
        animationsEnabled = animationsEnabled,
    ) {
        OutlinedTextField(
            value = phoneNumber,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp),
            label = { Text(stringResource(R.string.login_phone_label)) },
            placeholder = { Text(stringResource(R.string.login_phone_hint)) },
            singleLine = true,
            enabled = enabled,
            isError = hasError,
            textStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            colors = loginFieldColors(hasError),
        )
    }
}

@Composable
private fun LoginCodeInput(
    code: String,
    codeLength: Int?,
    enabled: Boolean,
    hasError: Boolean,
    errorMessage: String?,
    statusMessage: String?,
    animationsEnabled: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    LoginInputCard(
        hasError = hasError,
        errorMessage = errorMessage,
        statusMessage = statusMessage,
        animationsEnabled = animationsEnabled,
    ) {
        val knownLength = codeLength?.takeIf { it > 0 }
        if (knownLength == null) {
            // TDLib did not provide a length. Keep a conventional single field rather than
            // inventing a number of boxes or preventing submission.
            OutlinedTextField(
                value = code,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.login_code_label)) },
                singleLine = true,
                enabled = enabled,
                isError = hasError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (code.isNotBlank() && enabled) onDone() },
                ),
                colors = loginFieldColors(hasError),
            )
        } else {
            Text(
                text = stringResource(R.string.login_code_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CodeDigitsField(
                code = code,
                codeLength = knownLength,
                enabled = enabled,
                hasError = hasError,
                animationsEnabled = animationsEnabled,
                onValueChange = onValueChange,
                onDone = onDone,
            )
        }
    }
}

@Composable
private fun CodeDigitsField(
    code: String,
    codeLength: Int,
    enabled: Boolean,
    hasError: Boolean,
    animationsEnabled: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val codeLabel = stringResource(R.string.login_code_label)
    val codeBoxesDescription = stringResource(R.string.login_code_boxes_description)
    LaunchedEffect(enabled) {
        if (enabled) focusRequester.requestFocus()
    }

    // One real text field owns text, selection and paste. It is visually hidden; the boxes
    // below are affordances that move focus to this field, not separate ViewModel values.
    BasicTextField(
        value = code,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.NumberPassword,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(
            onDone = { if (code.length == codeLength && enabled) onDone() },
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .alpha(0f)
            .focusRequester(focusRequester)
            .semantics { contentDescription = codeLabel },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .horizontalScroll(rememberScrollState())
            .semantics { contentDescription = codeBoxesDescription },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(codeLength) { index ->
            CodeDigitBox(
                digit = code.getOrNull(index),
                index = index,
                active = index == code.length && code.length < codeLength,
                enabled = enabled,
                hasError = hasError,
                animationsEnabled = animationsEnabled,
                onClick = { focusRequester.requestFocus() },
                modifier = Modifier.sizeIn(minWidth = 52.dp, minHeight = 52.dp),
            )
        }
    }
}

@Composable
private fun CodeDigitBox(
    digit: Char?,
    index: Int,
    active: Boolean,
    enabled: Boolean,
    hasError: Boolean,
    animationsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = remember { Animatable(0.8f) }
    LaunchedEffect(digit, animationsEnabled) {
        if (digit == null) {
            scale.snapTo(0.8f)
            return@LaunchedEffect
        }
        if (animationsEnabled) {
            scale.snapTo(0.8f)
            scale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        } else {
            scale.snapTo(1f)
        }
    }
    val borderColor = when {
        hasError -> MaterialTheme.colorScheme.error
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val description = stringResource(R.string.login_code_digit, index + 1)
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(LoginDigitShape)
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .border(
                width = if (hasError) 2.dp else 1.dp,
                color = borderColor,
                shape = LoginDigitShape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = digit?.toString().orEmpty(),
            style = MaterialTheme.typography.headlineSmall,
            color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun LoginPasswordInput(
    password: String,
    enabled: Boolean,
    hasError: Boolean,
    errorMessage: String?,
    statusMessage: String?,
    animationsEnabled: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    LoginInputCard(
        hasError = hasError,
        errorMessage = errorMessage,
        statusMessage = statusMessage,
        animationsEnabled = animationsEnabled,
    ) {
        OutlinedTextField(
            value = password,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.login_password_label)) },
            singleLine = true,
            enabled = enabled,
            isError = hasError,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(
                    onClick = { passwordVisible = !passwordVisible },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff
                        else Icons.Rounded.Visibility,
                        contentDescription = stringResource(
                            if (passwordVisible) R.string.login_hide_password
                            else R.string.login_show_password,
                        ),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (password.isNotEmpty() && enabled) onDone() },
            ),
            colors = loginFieldColors(hasError),
        )
    }
}

@Composable
private fun LoginInputCard(
    hasError: Boolean,
    errorMessage: String?,
    statusMessage: String?,
    animationsEnabled: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = if (animationsEnabled) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    )
                } else {
                    snap()
                },
            ),
        shape = LoginCardShape,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(
            width = if (hasError) 2.dp else 1.dp,
            color = if (hasError) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        val compact = LocalConfiguration.current.fontScale > 1.3f
        Column(
            modifier = Modifier.padding(if (compact) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
            content = content,
        )
    }
}

@Composable
private fun loginFieldColors(hasError: Boolean) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = if (hasError) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = if (hasError) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.outline,
    errorBorderColor = MaterialTheme.colorScheme.error,
    focusedLabelColor = if (hasError) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    cursorColor = MaterialTheme.colorScheme.primary,
)

private enum class LoginButtonState {
    IDLE,
    LOADING,
    SUCCESS,
}

@Composable
private fun LoginActionButton(
    actionLabel: String,
    buttonState: LoginButtonState,
    canSubmit: Boolean,
    animationsEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val actionDescription = when (buttonState) {
        LoginButtonState.IDLE -> actionLabel
        LoginButtonState.LOADING -> stringResource(R.string.login_loading)
        LoginButtonState.SUCCESS -> stringResource(R.string.login_success)
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val buttonWidth by animateDpAsState(
            targetValue = if (buttonState == LoginButtonState.IDLE) maxWidth else LoginButtonSize,
            animationSpec = if (animationsEnabled) {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                )
            } else {
                snap()
            },
        )
        val cornerRadius by animateDpAsState(
            targetValue = if (buttonState == LoginButtonState.IDLE) 20.dp else 32.dp,
            animationSpec = if (animationsEnabled) spring() else snap(),
        )
        Button(
            onClick = onClick,
            enabled = buttonState == LoginButtonState.IDLE && canSubmit,
            modifier = Modifier
                .align(Alignment.Center)
                .width(buttonWidth)
                .height(LoginButtonSize)
                .semantics { contentDescription = actionDescription },
            shape = RoundedCornerShape(cornerRadius),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = if (buttonState == LoginButtonState.IDLE) {
                    MaterialTheme.colorScheme.surfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
                disabledContentColor = if (buttonState == LoginButtonState.IDLE) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onPrimary
                },
            ),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            Crossfade(
                targetState = buttonState,
                animationSpec = if (animationsEnabled) tween(durationMillis = 160) else snap(),
            ) { current ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    when (current) {
                        LoginButtonState.IDLE -> Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                        LoginButtonState.LOADING -> CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        LoginButtonState.SUCCESS -> Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginClosedContent(
    errorMessage: String?,
    animationsEnabled: Boolean,
    onRestart: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.login_closed_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.login_closed),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        errorMessage?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LoginActionButton(
            actionLabel = stringResource(R.string.login_restart),
            buttonState = LoginButtonState.IDLE,
            canSubmit = true,
            animationsEnabled = animationsEnabled,
            onClick = onRestart,
        )
    }
}
