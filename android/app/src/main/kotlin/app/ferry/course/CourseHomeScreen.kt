package app.ferry.course

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ferry.R

/** 课程主页（F1 必做）：课程名与学科、"导入 PDF"、本课文档列表（点开进阅读页）。 */
@Composable
fun CourseHomeScreen(state: CourseHomeState.Ready, onImportPdf: () -> Unit, onOpenDocument: (String) -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier.safeDrawingPadding(),
            contentPadding = PaddingValues(vertical = 24.dp)
        ) {
            item { Header(state, onImportPdf) }
            if (state.documents.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.course_documents_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                    )
                }
            }
            items(state.documents, key = { it.id }) { doc ->
                DocumentRow(doc, onOpen = { onOpenDocument(doc.id) })
                HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp))
            }
        }
    }
}

@Composable
private fun Header(state: CourseHomeState.Ready, onImportPdf: () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = state.name,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = stringResource(subjectLabel(state.subject)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onImportPdf, modifier = Modifier.fillMaxWidth().testTag(CourseTags.IMPORT)) {
            Text(stringResource(R.string.import_pick_pdf))
        }
        Text(
            text = stringResource(R.string.course_documents_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun DocumentRow(doc: CourseDocument, onOpen: () -> Unit) {
    ListItem(
        headlineContent = { Text(doc.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(stringResource(R.string.course_document_pages, doc.pageCount)) },
        // 与页面背景一致（默认的 surface 色在深色主题下和背景不同）
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 8.dp)
            .testTag(CourseTags.DOCUMENT_PREFIX + doc.id)
    )
}
