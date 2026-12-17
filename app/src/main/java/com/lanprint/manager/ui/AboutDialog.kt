package com.lanprint.manager.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private const val LICENSE_URL = "https://polyformproject.org/licenses/noncommercial/1.0.0"

@Composable
fun AboutDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val haptics = rememberMochiHaptics()

    val versionLabel = remember {
        runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val vName = pi.versionName ?: "1.2.1"
            val vCode = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
            "v$vName ($vCode)"
        }.getOrDefault("v1.2.1")
    }

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "无法打开链接：$url", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = cs.surface,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 14.dp, vertical = 18.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "关于局域网打印",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        haptics.tick()
                        onDismiss()
                    }) {
                        Icon(AppIcons.Close, contentDescription = "关闭")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Hero app identity card
                    Surface(
                        color = cs.primaryContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .background(cs.primary, RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    AppIcons.Print,
                                    contentDescription = null,
                                    tint = cs.onPrimary,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "LanPrint · 局域网打印",
                                    color = cs.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(
                                        color = cs.primary.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            text = versionLabel,
                                            color = cs.onPrimaryContainer,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                        )
                                    }
                                    Surface(
                                        color = cs.secondaryContainer,
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            text = "Vibe Code",
                                            color = cs.onSecondaryContainer,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = "轻量级 IP 局域网通用激光打印机客户端与系统打印服务",
                                    color = cs.onPrimaryContainer.copy(alpha = 0.82f),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    // Author & metadata card
                    Surface(
                        color = cs.surfaceContainerLow,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("作者与项目信息", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = cs.onSurface)
                            AboutInfoRow(label = "作者", value = "LZR_114514")
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                            AboutInfoRow(label = "当前版本", value = versionLabel)
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                            AboutInfoRow(label = "包名", value = context.packageName)
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                            AboutInfoRow(label = "开发方式", value = "Vibe Code（AI 辅助编写与迭代）")
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                            AboutInfoRow(label = "开源协议", value = "PolyForm Noncommercial 1.0.0")
                        }
                    }

                    // License terms card
                    Surface(
                        color = cs.surfaceContainerLow,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("开源与授权协议", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = cs.onSurface)
                            Text(
                                text = "本项目遵循 PolyForm Noncommercial License 1.0.0（禁止商业使用协议）：\n" +
                                    "• 允许：个人学习、研究、测试、自用，以及面向非商业目的的源码修改、二次开发与分发（分发时需保留本协议与 Required Notice 声明）。\n" +
                                    "• 禁止：任何形式的商业用途、商业分发、企业商业生产部署或以营利为目的的二次打包与售卖。",
                                color = cs.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                            )
                            Surface(
                                color = cs.secondaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        haptics.tick()
                                        openExternalUrl(LICENSE_URL)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "查看 PolyForm Noncommercial 1.0.0 原文",
                                        color = cs.onSecondaryContainer,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Icon(
                                        AppIcons.OpenSettings,
                                        contentDescription = null,
                                        tint = cs.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Vibe Code & Disclaimer card
                    Surface(
                        color = cs.surfaceContainerLow,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Vibe Code 与免责声明", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = cs.onSurface)
                            Text(
                                text = "• 本软件为 Vibe Code 项目（由 AI 辅助设计、编码与调试），按「现状 (AS IS)」提供，不附带任何明示或默示担保。\n" +
                                    "• 所有打印任务均在本地局域网直连打印机完成，不上传文档数据至任何外部服务器。\n" +
                                    "• 如因使用、修改本软件造成纸张/耗材浪费、设备异常或其他损失，作者 LZR_114514 不承担赔偿责任。\n" +
                                    "• Required Notice: LanPrint by LZR_114514 (Vibe Code Project) — PolyForm Noncommercial License 1.0.0.",
                                color = cs.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("关闭")
                }
            }
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = cs.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = cs.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
