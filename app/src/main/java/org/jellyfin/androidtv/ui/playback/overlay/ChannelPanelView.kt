package org.jellyfin.androidtv.ui.playback.overlay

import android.content.Context
import android.util.AttributeSet
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.livetv.ChannelListTab
import org.jellyfin.androidtv.ui.livetv.ChannelPanelContent
import org.jellyfin.androidtv.ui.livetv.ChannelRowModel
import org.jellyfin.androidtv.ui.livetv.GuideTiming
import org.jellyfin.androidtv.ui.livetv.coerceTab
import org.jellyfin.androidtv.ui.livetv.initialRowIndex
import org.jellyfin.androidtv.ui.livetv.programProgress
import org.jellyfin.sdk.model.api.BaseItemDto
import org.koin.compose.koinInject
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.collectLatest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

data class ChannelPanelState(
	val visible: Boolean = false,
	/** Rows of every category, prepared when the channels are loaded */
	val content: ChannelPanelContent = ChannelPanelContent(),
	val currentChannelId: UUID? = null,
	val loading: Boolean = false,
	/** Incremented every time the panel is opened to reset the focus and auto hide timer */
	val openCount: Int = 0,
	/** Last selected category, kept while the panel is closed and opened again during the playback session */
	val tab: ChannelListTab = ChannelListTab.ALL,
)

private const val AUTO_HIDE_DELAY_MS = 10_000L
private const val PROGRESS_REFRESH_MS = 30_000L

private val PanelBackground = Color(0xE6101418)
private val RowFocusedBackground = Color(0xFF263238)
private val AccentColor = Color(0xFF00A4DC)
private val SecondaryText = Color(0xFFB0BEC5)
internal val ChannelTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

/** Height in pixels of the channel logos, the same size is requested everywhere so the memory cache is hit. */
internal const val CHANNEL_LOGO_HEIGHT = 96
private const val CHANNEL_LOGO_WIDTH = 134

/** Request for a channel logo, used by the rows and to load the logos in advance (same key, no crossfade). */
internal fun channelLogoRequest(context: Context, url: String): ImageRequest = ImageRequest.Builder(context)
	.data(url)
	.size(Size(CHANNEL_LOGO_WIDTH, CHANNEL_LOGO_HEIGHT))
	.crossfade(false)
	.build()

@Composable
fun ChannelPanel(
	state: ChannelPanelState,
	onSelect: (BaseItemDto) -> Unit,
	onToggleFavorite: (BaseItemDto) -> Unit,
	onTabChange: (ChannelListTab) -> Unit,
	onClose: () -> Unit,
) {
	if (!state.visible) return

	val imageLoader = koinInject<ImageLoader>()
	val tabs = state.content.tabs
	val tab = coerceTab(state.tab, tabs)
	var returnToList by remember { mutableIntStateOf(0) }
	val railRequester = remember { FocusRequester() }
	// Not a compose state, a key press must not recompose the list
	val interactions = remember { MutableStateFlow(0) }
	var now by remember { mutableStateOf(LocalDateTime.now()) }
	val listState = rememberLazyListState()
	val focusRequester = remember { FocusRequester() }
	val items = state.content.rowsFor(tab)
	// Row that gets the focus when the list opens or the focus comes back from the categories
	val initialId = remember(items, state.currentChannelId) {
		items.getOrNull(initialRowIndex(items, state.currentChannelId))?.id
	}
	var categorySwitchStart by remember { mutableLongStateOf(0L) }

	// Auto hide when the remote is not used
	LaunchedEffect(state.openCount) {
		interactions.collectLatest {
			delay(AUTO_HIDE_DELAY_MS)
			onClose()
		}
	}

	// Keep the progress bars up to date
	LaunchedEffect(Unit) {
		while (true) {
			delay(PROGRESS_REFRESH_MS)
			now = LocalDateTime.now()
		}
	}

	// Focus the playing channel when the list opens or the channels are loaded for the first time, the same happens
	// when the focus returns from the category rail
	LaunchedEffect(state.openCount, !state.content.isEmpty, returnToList) {
		now = LocalDateTime.now()
		if (items.isEmpty()) return@LaunchedEffect
		val index = initialRowIndex(items, state.currentChannelId)
		listState.scrollToItem((index - 2).coerceAtLeast(0))
		repeat(3) {
			withFrameNanos { }
			if (runCatching { focusRequester.requestFocus() }.isSuccess) {
				GuideTiming.log("channel panel list focused")
				return@LaunchedEffect
			}
		}
	}

	// The rows of the new category are already prepared, wait for them to be laid out to measure the switch
	LaunchedEffect(tab) {
		if (categorySwitchStart == 0L) return@LaunchedEffect
		repeat(2) { withFrameNanos { } }
		GuideTiming.log("channel panel category switch", categorySwitchStart, "tab=$tab rows=${items.size}")
		categorySwitchStart = 0L
	}

	// A long press of OK that started before the panel opened must not be handled by a row
	var centerPressed by remember { mutableStateOf(false) }

	// Holding OK on a row toggles its favourite. Handled here from the key repeat so it does not depend on
	// the gesture timing of the row and works the same with every remote.
	var focusedChannel by remember { mutableStateOf<BaseItemDto?>(null) }
	var longPressHandled by remember { mutableStateOf(false) }

	Box(
		modifier = Modifier.fillMaxSize(),
		contentAlignment = Alignment.CenterEnd,
	) {
		Row(
			modifier = Modifier
				.fillMaxHeight()
				.fillMaxWidth(0.4f)
				.background(PanelBackground)
				.onPreviewKeyEvent { event ->
					// Any key, also on the category rail, restarts the auto hide timer
					interactions.value++
					val key = event.key
					when {
						key == Key.Back || key == Key.Escape || key == Key.ButtonB -> {
							if (event.type == KeyEventType.KeyUp) onClose()
							true
						}

						key == Key.DirectionCenter || key == Key.Enter -> when (event.type) {
							KeyEventType.KeyDown -> {
								val repeat = event.nativeKeyEvent.repeatCount
								if (repeat == 0) {
									centerPressed = true
									longPressHandled = false
								}
								if (repeat == 1 && centerPressed && !longPressHandled) {
									focusedChannel?.let {
										longPressHandled = true
										onToggleFavorite(it)
									}
								}
								!centerPressed || longPressHandled
							}

							KeyEventType.KeyUp -> (!centerPressed || longPressHandled).also {
								centerPressed = false
								longPressHandled = false
							}
							else -> false
						}

						else -> false
					}
				}
				.padding(top = 24.dp, bottom = 24.dp),
		) {
			Column(modifier = Modifier.weight(1f)) {
				when {
					items.isEmpty() -> Text(
						text = stringResource(if (state.loading) R.string.lbl_loading_elipses else R.string.lbl_channel_list_empty),
						color = SecondaryText,
						fontSize = 16.sp,
						modifier = Modifier.padding(16.dp),
					)

					else -> LazyColumn(
						state = listState,
						modifier = Modifier.fillMaxSize(),
					) {
						items(items, key = { it.id }, contentType = { "channel" }) { row ->
							ChannelRow(
								row = row,
								imageLoader = imageLoader,
								isCurrent = row.id == state.currentChannelId,
								now = now,
								isLast = row === items.last(),
								onClick = { onSelect(row.channel) },
								onLongClick = { onToggleFavorite(row.channel) },
								onFocusedRow = { focusedChannel = row.channel },
								onClose = onClose,
								onRight = { if (tabs.size > 1) runCatching { railRequester.requestFocus() } },
								modifier = if (row.id == initialId) Modifier.focusRequester(focusRequester) else Modifier,
							)
						}
					}
				}
			}

			// Vertical category rail on the right edge, up and down select a category and filter the list
			Column(
				modifier = Modifier
					.fillMaxHeight()
					.width(124.dp)
					.padding(end = 8.dp),
				verticalArrangement = Arrangement.Center,
			) {
				tabs.forEachIndexed { index, entry ->
					ChannelTabChip(
						label = stringResource(entry.labelRes()),
						selected = tab == entry,
						onFocused = {
							if (entry != tab) {
								categorySwitchStart = GuideTiming.now()
								// Applied in the next layout pass, the new rows are never laid out at the old position
								listState.requestScrollToItem(0)
								onTabChange(entry)
							}
						},
						onReturn = { returnToList++ },
						isFirst = index == 0,
						isLast = index == tabs.lastIndex,
						modifier = if (tab == entry) Modifier.focusRequester(railRequester) else Modifier,
					)
				}
			}
		}
	}
}

private fun ChannelListTab.labelRes() = when (this) {
	ChannelListTab.ALL -> R.string.lbl_channel_list_all
	ChannelListTab.FAVORITES -> R.string.lbl_favorites
	ChannelListTab.RECENT -> R.string.lbl_channel_list_recent
	ChannelListTab.MOVIES -> R.string.lbl_channel_list_movies
	ChannelListTab.SERIES -> R.string.lbl_channel_list_series
	ChannelListTab.KIDS -> R.string.lbl_channel_list_kids
	ChannelListTab.NEWS -> R.string.lbl_channel_list_news
	ChannelListTab.SPORTS -> R.string.lbl_channel_list_sports
	ChannelListTab.MUSIC -> R.string.lbl_channel_list_music
	ChannelListTab.RADIO -> R.string.lbl_channel_list_radio
}

@Composable
private fun ChannelTabChip(
	label: String,
	selected: Boolean,
	onFocused: () -> Unit,
	onReturn: () -> Unit,
	isFirst: Boolean,
	isLast: Boolean,
	modifier: Modifier = Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	var focused by remember { mutableStateOf(false) }

	Box(
		modifier = modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(16.dp))
			.background(if (focused) RowFocusedBackground else Color.Transparent)
			.onFocusChanged {
				focused = it.isFocused
				if (it.isFocused) onFocused()
			}
			.onKeyEvent { event ->
				// Keep focus inside the rail, left goes back to the channels
				if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
				when (event.key) {
					Key.DirectionUp -> isFirst
					Key.DirectionDown -> isLast
					Key.DirectionRight -> true
					Key.DirectionLeft -> {
						onReturn()
						true
					}

					else -> false
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				role = Role.Tab,
				onClick = onReturn,
			)
			.padding(horizontal = 14.dp, vertical = 8.dp),
	) {
		Text(
			text = label,
			color = if (selected) Color.White else SecondaryText,
			fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
			fontSize = 16.sp,
		)
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelRow(
	row: ChannelRowModel,
	imageLoader: ImageLoader,
	isCurrent: Boolean,
	now: LocalDateTime,
	isLast: Boolean,
	onClick: () -> Unit,
	onLongClick: () -> Unit,
	onFocusedRow: () -> Unit,
	onClose: () -> Unit,
	onRight: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	var focused by remember { mutableStateOf(false) }
	val channel = row.channel
	val program = channel.currentProgram
	val progress = programProgress(row.programStart, row.programEnd, now)

	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = modifier
			.fillMaxWidth()
			.height(68.dp)
			.padding(horizontal = 8.dp, vertical = 2.dp)
			.clip(RoundedCornerShape(6.dp))
			.background(if (focused) RowFocusedBackground else Color.Transparent)
			.onFocusChanged {
				focused = it.isFocused
				if (it.isFocused) onFocusedRow()
			}
			.onKeyEvent { event ->
				if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
				when (event.key) {
					// The list is not horizontal, left closes it and right moves to the category rail
					Key.DirectionLeft -> {
						onClose()
						true
					}

					Key.DirectionRight -> {
						onRight()
						true
					}

					Key.DirectionDown -> isLast
					else -> false
				}
			}
			.combinedClickable(
				interactionSource = interactionSource,
				indication = null,
				role = Role.Button,
				onClick = onClick,
				onLongClick = onLongClick,
			)
			.padding(horizontal = 8.dp),
		horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Box(
			modifier = Modifier
				.width(4.dp)
				.height(36.dp)
				.clip(RoundedCornerShape(2.dp))
				.background(if (isCurrent) AccentColor else Color.Transparent)
		)

		Text(
			text = channel.number.orEmpty(),
			color = SecondaryText,
			fontSize = 15.sp,
			textAlign = TextAlign.End,
			maxLines = 1,
			modifier = Modifier.width(40.dp),
		)

		Box(
			modifier = Modifier.size(width = 56.dp, height = 40.dp),
			contentAlignment = Alignment.Center,
		) {
			if (row.logoUrl != null) {
				val context = LocalContext.current
				val request = remember(row.logoUrl) { channelLogoRequest(context, row.logoUrl) }
				AsyncImage(
					model = request,
					imageLoader = imageLoader,
					contentDescription = null,
					contentScale = ContentScale.Fit,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}

		Column(
			modifier = Modifier.weight(1f),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = channel.name.orEmpty(),
					color = Color.White,
					fontSize = 15.sp,
					fontWeight = FontWeight.Bold,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f, fill = false),
				)
				if (channel.userData?.isFavorite == true) {
					Text(
						text = " ★",
						color = AccentColor,
						fontSize = 14.sp,
					)
				}
			}

			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(
					text = program?.name.orEmpty(),
					color = SecondaryText,
					fontSize = 13.sp,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.weight(1f),
				)
				row.endTime?.let { endTime ->
					Text(
						text = endTime,
						color = SecondaryText,
						fontSize = 12.sp,
						maxLines = 1,
						modifier = Modifier.padding(start = 6.dp),
					)
				}
			}

			if (progress != null) {
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.height(3.dp)
						.clip(RoundedCornerShape(2.dp))
						.background(Color(0x33FFFFFF))
				) {
					Box(
						modifier = Modifier
							.fillMaxHeight()
							.fillMaxWidth(progress)
							.background(AccentColor)
					)
				}
			}
		}
	}
}

/** Compose host for the channel list that is shown over Live TV playback. */
class ChannelPanelView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyle: Int = 0,
) : AbstractComposeView(context, attrs, defStyle) {
	val state = MutableStateFlow(ChannelPanelState())

	var onSelect: (BaseItemDto) -> Unit = {}
	var onToggleFavorite: (BaseItemDto) -> Unit = {}
	var onClose: () -> Unit = {}

	@Composable
	override fun Content() {
		val current by state.collectAsState()
		ChannelPanel(
			state = current,
			onSelect = onSelect,
			onToggleFavorite = onToggleFavorite,
			onTabChange = { tab -> state.value = state.value.copy(tab = tab) },
			onClose = onClose,
		)
	}
}
