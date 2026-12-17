package com.portfoliotracker.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import com.portfoliotracker.data.AppPreferences
import com.portfoliotracker.data.PortfolioState
import com.portfoliotracker.domain.FICalculator
import com.portfoliotracker.domain.Formatters.formatted1
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.PortfolioMetrics
import com.portfoliotracker.ui.components.SegmentedControl
import com.portfoliotracker.ui.theme.AppTheme

enum class NavigationItem(val title: String, val icon: ImageVector) {
    DASHBOARD("Dashboard", Icons.Default.PieChart),
    BANKING("Banking & FDs", Icons.Default.AccountBalance),
    EXPENSES("Expenses", Icons.Default.ShoppingBag),
    ASSETS("All Assets", Icons.Default.ShowChart),
    CATEGORIES("Categories", Icons.Default.GridView),
    FLOWS("Flows & Cash", Icons.Default.SwapVert),
    BUY_DECISION_HELPER("Buy Decision Helper", Icons.Default.AddShoppingCart),
    PASSIVE_INCOME("Passive Income", Icons.Default.Payments),
    REMINDERS("Reminders", Icons.Default.EventNote),
    IMPORT_WIZARD("Import Wizard", Icons.Default.Download),
    REBALANCER("Rebalancer", Icons.Default.Balance),
    TAX_PLANNER("Tax Liability Planner", Icons.Default.Percent),
    FI_TRACKER("Time to FI", Icons.Default.LocalFireDepartment),
    BROKERS("Brokers", Icons.Default.Business),
    CURRENCIES("Currencies", Icons.Default.AttachMoney)
}

@Composable
fun SplashScreenView() {
    val infiniteTransition = rememberInfiniteTransition(label = "splash")
    val scale by infiniteTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scale"
    )
    val progress by infiniteTransition.animateFloat(
        initialValue = 0.1f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "progress"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B14)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset(y = (-40).dp)
                .scale(scale)
                .clip(CircleShape)
                .background(AppTheme.Accent.copy(alpha = 0.15f))
                .blur(60.dp)
        )
        Column(
            modifier = Modifier.fillMaxSize().padding(vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(1.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .scale(scale)
                            .alpha(0.35f)
                            .clip(CircleShape)
                            .background(AppTheme.Accent.copy(alpha = 0.35f))
                    )
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(AppTheme.HeroGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.ShowChart,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "PORTFOLIO",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 6.sp,
                        color = Color.White
                    )
                    Text(
                        "TRACKER",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 10.sp,
                        color = AppTheme.AccentSecondary
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(AppTheme.ProfitGradient)
                    )
                }
                Text(
                    "LOADING ASSETS...",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = Color.White.copy(alpha = 0.45f)
                )
            }
        }
    }
}

@Composable
fun LoginView(onLogin: (String, String) -> Unit) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                )
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Portfolio Tracker", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Login or register to enter the portfolio.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (Optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val enabled = username.trim().isNotEmpty()
            Button(
                onClick = { onLogin(username, password) },
                enabled = enabled,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                contentPadding = PaddingValues(),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (enabled) AppTheme.HeroGradient
                            else Brush.horizontalGradient(listOf(Color.Gray.copy(alpha = 0.4f), Color.Gray.copy(alpha = 0.4f)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Login / Register", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
fun LayoutAndThemeSettingsDialog(
    prefs: AppPreferences,
    onSetClassicTabBar: (Boolean) -> Unit,
    onSetColorScheme: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val themeKeys = listOf("system", "light", "dark")
    val themeLabels = listOf("System", "Light", "Dark")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Layout & Appearance Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("NAVIGATION LAYOUT STYLE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SegmentedControl(
                        options = listOf("Sidebar Drawer", "Classic TabBar"),
                        selectedIndex = if (prefs.useClassicTabBarLayout) 1 else 0,
                        onSelect = { onSetClassicTabBar(it == 1) }
                    )
                    Text(
                        "Choose between sidebar drawer navigation or classic bottom tabs.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("COLOR THEME", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SegmentedControl(
                        options = themeLabels,
                        selectedIndex = themeKeys.indexOf(prefs.colorSchemeOption).coerceAtLeast(0),
                        onSelect = { onSetColorScheme(themeKeys[it]) }
                    )
                    Text(
                        "Select your preferred visual appearance. High-contrast colors adapt cleanly in Light and Dark modes.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
fun SidebarDrawerContent(
    state: PortfolioState,
    prefs: AppPreferences,
    selectedItem: NavigationItem,
    onSelectItem: (NavigationItem) -> Unit,
    onOpenLayoutSettings: () -> Unit
) {
    val totalNetworth = remember(state) { PortfolioMetrics.totalPortfolioNetworthINR(state) }
    val fiSummary = remember(totalNetworth, prefs) {
        val proj = FICalculator.projectFI(
            currentNetWorth = totalNetworth,
            targetGoal = prefs.fiTargetGoal,
            birthDateMillis = prefs.fiBirthDateMillis,
            monthlySIP = prefs.fiMonthlySIP,
            returnRate = prefs.fiReturnRate,
            inflationRate = prefs.fiInflationRate,
            safeWithdrawalRate = prefs.fiSafeWithdrawalRate
        )
        if (proj.monthsNeeded == 0) "ACHIEVED! 🎉"
        else "${proj.monthsNeeded / 12}y ${proj.monthsNeeded % 12}m (${proj.progressPercentage.formatted1()}%)"
    }

    ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Portfolio", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))

            // PORTFOLIO SUMMARY Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("PORTFOLIO SUMMARY", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("NETWORTH (EST.)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("₹${totalNetworth.formattedComma()}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${state.categories.size} Categories", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${state.assets.size} Assets", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("TIME TO FI", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(fiSummary, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        }
                        Icon(Icons.Default.LocalFireDepartment, contentDescription = null, tint = AppTheme.Warning)
                    }
                }
            }

            DrawerSectionHeader("OVERVIEW")
            DrawerNavItem(NavigationItem.DASHBOARD, selectedItem == NavigationItem.DASHBOARD) { onSelectItem(NavigationItem.DASHBOARD) }
            DrawerNavItem(NavigationItem.BANKING, selectedItem == NavigationItem.BANKING) { onSelectItem(NavigationItem.BANKING) }
            DrawerNavItem(NavigationItem.EXPENSES, selectedItem == NavigationItem.EXPENSES) { onSelectItem(NavigationItem.EXPENSES) }
            DrawerNavItem(NavigationItem.ASSETS, selectedItem == NavigationItem.ASSETS) { onSelectItem(NavigationItem.ASSETS) }
            DrawerNavItem(NavigationItem.CATEGORIES, selectedItem == NavigationItem.CATEGORIES) { onSelectItem(NavigationItem.CATEGORIES) }

            DrawerSectionHeader("TRANSACTIONS & CASH")
            DrawerNavItem(NavigationItem.FLOWS, selectedItem == NavigationItem.FLOWS) { onSelectItem(NavigationItem.FLOWS) }
            DrawerNavItem(NavigationItem.BUY_DECISION_HELPER, selectedItem == NavigationItem.BUY_DECISION_HELPER) { onSelectItem(NavigationItem.BUY_DECISION_HELPER) }
            DrawerNavItem(NavigationItem.PASSIVE_INCOME, selectedItem == NavigationItem.PASSIVE_INCOME) { onSelectItem(NavigationItem.PASSIVE_INCOME) }
            DrawerNavItem(NavigationItem.REMINDERS, selectedItem == NavigationItem.REMINDERS) { onSelectItem(NavigationItem.REMINDERS) }

            DrawerSectionHeader("ANALYTICS & TOOLS")
            DrawerNavItem(NavigationItem.FI_TRACKER, selectedItem == NavigationItem.FI_TRACKER) { onSelectItem(NavigationItem.FI_TRACKER) }
            DrawerNavItem(NavigationItem.IMPORT_WIZARD, selectedItem == NavigationItem.IMPORT_WIZARD) { onSelectItem(NavigationItem.IMPORT_WIZARD) }
            DrawerNavItem(NavigationItem.REBALANCER, selectedItem == NavigationItem.REBALANCER) { onSelectItem(NavigationItem.REBALANCER) }
            DrawerNavItem(NavigationItem.TAX_PLANNER, selectedItem == NavigationItem.TAX_PLANNER) { onSelectItem(NavigationItem.TAX_PLANNER) }

            DrawerSectionHeader("SETTINGS")
            DrawerNavItem(NavigationItem.BROKERS, selectedItem == NavigationItem.BROKERS) { onSelectItem(NavigationItem.BROKERS) }
            DrawerNavItem(NavigationItem.CURRENCIES, selectedItem == NavigationItem.CURRENCIES) { onSelectItem(NavigationItem.CURRENCIES) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenLayoutSettings)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.Palette, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(20.dp))
                Text("Layout & Theme", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun DrawerSectionHeader(title: String) {
    Text(
        title,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp)
    )
}

@Composable
private fun DrawerNavItem(item: NavigationItem, selected: Boolean, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(item.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = { Icon(item.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(44.dp)
    )
}
