package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo

@Composable
internal fun BankBrandBadge(
    brandId: String?,
    institutionName: String? = null,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val brand =
        BrazilianBankBrand.fromId(brandId)
            ?: BrazilianBankBrand.resolveFromHints(listOf(institutionName))
    if (brand != null) {
        val brandColor = Color(brand.accentHex)
        Box(
            modifier =
                modifier
                    .size(size)
                    .clip(RoundedCornerShape(5.dp))
                    .background(brandColor.copy(alpha = 0.22f))
                    .border(1.dp, brandColor.copy(alpha = 0.55f), RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = brand.monogram,
                style =
                    MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (brand.monogram.length >= 3) 7.sp else 9.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                color = brandColor,
                maxLines = 1,
            )
        }
    } else {
        Box(
            modifier =
                modifier
                    .size(size)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, LocalGystPalette.current.hairline, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.AccountBalance,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.62f),
            )
        }
    }
}

@Composable
internal fun BankHealthChip(
    s: AppStrings,
    item: OpenFinanceItemInfo,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (statusColor, statusSuffix) =
        when (item.status.uppercase()) {
            "CONSENT_EXPIRED" -> gystWarningColor() to " • ${s.v3.bankStatusRenew}"
            "LOGIN_ERROR" -> MaterialTheme.colorScheme.error to " • ${s.v3.bankStatusError}"
            else -> gystPositiveColor() to ""
        }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier =
            modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .border(1.dp, statusColor.copy(alpha = 0.35f), shape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(start = 5.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BankBrandBadge(
            brandId = item.brandId,
            institutionName = item.displayLabel,
            size = 18.dp,
        )
        Text(
            text = "${item.displayLabel}$statusSuffix",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
                Modifier
                    .size(6.dp)
                    .background(statusColor, CircleShape),
        )
    }
}
