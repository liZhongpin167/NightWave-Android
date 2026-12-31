package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

// The server supplies the directory and schedule; IDs below translate known titles only.
private val chartNames = mapOf(
    8888L to "Top 500",
    31308L to "Mainland China",
    6666L to "Rising hits",
    74534L to "New releases",
    85897L to "New Chinese sounds",
    100530L to "Channels hits",
    51341L to "Folk",
    59900L to "Instrumental",
    33160L to "Electronic",
    82831L to "Internet hits",
    87786L to "Chongqing",
    52144L to "Short video hits",
    59896L to "Rock",
    24971L to "DJ hits",
    80025L to "Traditional Chinese music",
    85432L to "Million saves",
    52767L to "Most saved on short video",
    84235L to "Hall of fame",
    33165L to "Cantonese classics",
    31310L to "Western hits",
    51340L to "Sad songs",
    31311L to "South Korea",
    31312L to "Japan",
    31313L to "Hong Kong",
    42807L to "JOOX Hong Kong",
    49225L to "Hits for the ’80s generation",
    54848L to "Taiwan",
    59895L to "R&B",
    44412L to "Rap pioneers",
    49223L to "Hits for the ’90s generation",
    42808L to "KKBOX",
    49224L to "Hits for the 2000s generation",
    33162L to "New anime and game music",
    35811L to "Member favorites",
    33166L to "Western classics",
    33163L to "Film and TV classics",
    59897L to "Jazz",
    59898L to "Country",
    65234L to "Kids",
    60170L to "Hokkien",
    46910L to "New variety show music",
    30972L to "KuGou originals",
    37361L to "Most identified",
    59899L to "Classical",
    4681L to "US Billboard",
    108332L to "Cantonese opera",
    25028L to "Beatport dance",
    108333L to "Peking opera",
    4680L to "UK singles",
    108335L to "Nanyin",
    38623L to "Melon Korea",
    4673L to "Oricon Japan",
    46868L to "Japan SS",
    36107L to "World hits",
    60171L to "Vietnamese",
    60172L to "Thai"
)

@Composable internal fun KgChart.title(): String =
    if (language().current == Language.EN) chartNames[id] ?: name else name

@Composable internal fun KgChartSheet(state: KugouState, close: () -> Unit, choose: (Long) -> Unit) {
    var daily by remember { mutableStateOf(false) }
    val rows = remember(state.directory, daily) { if (daily) state.directory.filter { it.daily } else state.directory }
    WaveSheet(close, frost = true) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            LibraryModeButton(word(R.string.kg_directory), !daily) { daily = false }
            LibraryModeButton(word(R.string.kg_daily_charts), daily) { daily = true }
            Spacer(Modifier.weight(1f))
            WaveTextButton(close) { Text(word(R.string.done)) }
        }
        when {
            state.chartLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            state.chartFailed -> WaveTextButton(state::loadCharts, Modifier.fillMaxWidth()) { Text(word(R.string.kg_retry)) }
            rows.isEmpty() -> Text(word(R.string.kg_no_items), Modifier.padding(16.dp))
            else -> key(daily) {
                LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.7f).padding(horizontal = 16.dp)) {
                    items(rows, key = { it.id }) { row ->
                        Row(Modifier.fillMaxWidth().waveClick { choose(row.id) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(row.title(), Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            val schedule = when {
                                row.daily -> word(R.string.chart_daily)
                                language().current != Language.EN -> row.frequency
                                row.frequency == "工作日" -> word(R.string.kg_weekdays)
                                '周' in row.frequency -> word(R.string.chart_weekly)
                                else -> ""
                            }
                            if (schedule.isNotEmpty()) Text(schedule, fontSize = 12.sp,
                                color = LocalContentColor.current.copy(alpha = .65f))
                            if (state.root.collection == row.id) Icon(Icons.Outlined.Check, null)
                        }
                        Rule()
                    }
                }
            }
        }
    }
}
