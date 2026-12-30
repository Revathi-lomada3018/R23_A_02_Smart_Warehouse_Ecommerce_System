package com.revathi.quickkart

import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip

data class CartItem(
    val name: String,
    val price: Int,
    val quantity: Int = 1,
    val category: String = "Other",
    val imageUrl: String = ""
)


data class DeliveryDetails(
    val name: String = "",
    val mobile: String = "",
    val address: String = "",
    val pinCode: String = ""
)

data class Order(
    val orderId: String,
    val items: List<CartItem>,
    val address: String,
    val total: Int,
    val status: String = "Order Placed",
    val customerId: String = "",
    val customerName: String = "Customer",
    val customerEmail: String = "Not available",
    val orderDate: String = "Date unavailable",
    val deliveryMobile: String = "",
    val pinCode: String = ""
)

private val Orange = Color(0xFFFF6B35)
private val Purple = Color(0xFF7B2FF7)

class MainActivity : ComponentActivity() {

    private fun saveOrderToFirestore(
        cartItems: List<CartItem>,
        details: DeliveryDetails,
        onResult: (Boolean, String?) -> Unit
    ) {
        val user = FirebaseAuth.getInstance().currentUser
        val uid = user?.uid
        if (uid == null) {
            onResult(false, "Please login again.")
            return
        }

        val total = cartItems.sumOf { it.price * it.quantity }
        val orderData = hashMapOf(
            "items" to cartItems.map {
                mapOf(
                    "name" to it.name,
                    "price" to it.price,
                    "quantity" to it.quantity,
                    "category" to it.category,
                    "imageUrl" to it.imageUrl
                )
            },
            "address" to details.address,
            "deliveryName" to details.name,
            "deliveryMobile" to details.mobile,
            "deliveryPinCode" to details.pinCode,
            "customerName" to details.name,
            "customerEmail" to (user.email ?: "Not available"),
            "total" to total,
            "status" to "Order Placed",
            "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
        )

        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("orders").add(orderData)
            .addOnSuccessListener { onResult(true, null) }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Order save failed") }
    }

    private fun parseOrder(document: com.google.firebase.firestore.DocumentSnapshot, uid: String): Order {
        val rawItems = document.get("items") as? List<*> ?: emptyList<Any>()
        val items = rawItems.mapNotNull { raw ->
            val map = raw as? Map<*, *> ?: return@mapNotNull null
            CartItem(
                name = map["name"] as? String ?: "",
                price = (map["price"] as? Number)?.toInt() ?: 0,
                quantity = (map["quantity"] as? Number)?.toInt() ?: 1,
                category = map["category"] as? String ?: "Other",
                imageUrl = map["imageUrl"] as? String ?: ""
            )
        }
        val date = document.getTimestamp("createdAt")?.toDate()?.let {
            java.text.SimpleDateFormat("dd-MM-yyyy hh:mm a", java.util.Locale.getDefault()).format(it)
        } ?: "Date unavailable"

        return Order(
            orderId = document.id,
            items = items,
            address = document.getString("address") ?: "",
            total = (document.get("total") as? Number)?.toInt() ?: 0,
            status = document.getString("status") ?: "Order Placed",
            customerId = uid,
            customerName = document.getString("deliveryName")
                ?: document.getString("customerName") ?: "Customer",
            customerEmail = document.getString("customerEmail") ?: "Not available",
            orderDate = date,
            deliveryMobile = document.getString("deliveryMobile") ?: "",
            pinCode = document.getString("deliveryPinCode") ?: ""
        )
    }

    private fun listenToOrdersFromFirestore(orders: MutableList<Order>): ListenerRegistration? {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return null
        return FirebaseFirestore.getInstance()
            .collection("users").document(uid).collection("orders")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    android.util.Log.e("QuickKart", "Order listener failed", error)
                    return@addSnapshotListener
                }
                orders.clear()
                snapshot.documents.forEach { orders.add(parseOrder(it, uid)) }
            }
    }

    private fun loadAllOrdersForAdmin(orders: MutableList<Order>, onError: (String) -> Unit) {
        FirebaseFirestore.getInstance().collectionGroup("orders").get()
            .addOnSuccessListener { result ->
                orders.clear()
                result.documents.forEach { doc ->
                    val uid = doc.reference.parent.parent?.id ?: return@forEach
                    orders.add(parseOrder(doc, uid))
                }
            }
            .addOnFailureListener {
                onError(it.localizedMessage ?: "Unable to load orders. Check admin access.")
            }
    }

    private fun updateOrderStatus(order: Order, newStatus: String, onResult: (Boolean, String?) -> Unit) {
        if (newStatus !in listOf("Order Placed", "Processing", "Shipped", "Delivered")) {
            onResult(false, "Invalid order status")
            return
        }
        FirebaseFirestore.getInstance()
            .collection("users").document(order.customerId)
            .collection("orders").document(order.orderId)
            .update("status", newStatus)
            .addOnSuccessListener { onResult(true, null) }
            .addOnFailureListener { onResult(false, it.localizedMessage ?: "Status update failed") }
    }
    private fun cancelOrder(
        order: Order,
        onResult: (Boolean, String?) -> Unit
    ) {
        val db = FirebaseFirestore.getInstance()

        val orderRef = db.collection("users")
            .document(order.customerId)
            .collection("orders")
            .document(order.orderId)

        db.runTransaction { transaction ->

            val snapshot = transaction.get(orderRef)
            val currentStatus = snapshot.getString("status")

            if (currentStatus != "Order Placed") {
                throw Exception("Only Order Placed orders can be cancelled.")
            }

            transaction.update(orderRef, "status", "Cancelled")

        }.addOnSuccessListener {
            onResult(true, null)
        }.addOnFailureListener {
            onResult(false, it.localizedMessage ?: "Cancellation failed")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("QuickKartPrefs", MODE_PRIVATE)

        setContent {
            MaterialTheme {
                val nav = rememberNavController()
                val cartItems = remember {
                    val list = mutableStateListOf<CartItem>()
                    val saved = prefs.getString("cartItems", null)
                    if (saved != null) try {
                        val array = org.json.JSONArray(saved)
                        for (i in 0 until array.length()) {
                            val item = array.getJSONObject(i)
                            list.add(CartItem(
                                name = item.getString("name"),
                                price = item.getInt("price"),
                                quantity = item.getInt("quantity"),
                                category = item.optString("category", "Other"),
                                imageUrl = item.optString("imageUrl", "")
                            ))
                        }
                    } catch (e: Exception) { e.printStackTrace() }
                    list
                }
                val wishlistItems = remember {
                    val list = mutableStateListOf<CartItem>()
                    val saved = prefs.getString("wishlistItems", null)
                    if (saved != null) try {
                        val array = org.json.JSONArray(saved)
                        for (i in 0 until array.length()) {
                            val item = array.getJSONObject(i)
                            list.add(CartItem(
                                name = item.getString("name"),
                                price = item.getInt("price"),
                                category = item.optString("category", "Other"),
                                imageUrl = item.optString("imageUrl", "")
                            ))
                        }
                    } catch (e: Exception) { e.printStackTrace() }
                    list
                }

                LaunchedEffect(wishlistItems.toList()) {
                    val array = org.json.JSONArray()
                    wishlistItems.forEach { item ->
                        array.put(org.json.JSONObject().apply {
                            put("name", item.name)
                            put("price", item.price)
                            put("category", item.category)
                            put("imageUrl", item.imageUrl)
                        })
                    }
                    prefs.edit().putString("wishlistItems", array.toString()).apply()
                }

                LaunchedEffect(cartItems.toList()) {
                    val array = org.json.JSONArray()
                    cartItems.forEach { item ->
                        array.put(org.json.JSONObject().apply {
                            put("name", item.name)
                            put("price", item.price)
                            put("quantity", item.quantity)
                            put("category", item.category)
                            put("imageUrl", item.imageUrl)
                        })
                    }
                    prefs.edit().putString("cartItems", array.toString()).apply()
                }

                val orders = remember { mutableStateListOf<Order>() }

                NavHost(navController = nav, startDestination = "login") {
                    composable("login") {
                        LoginScreen(
                            onSignUpClick = { nav.navigate("register") },
                            onLoginSuccess = {
                                nav.navigate("home") { popUpTo("login") { inclusive = true } }
                            }
                        )
                    }
                    composable("register") {
                        RegistrationScreen(onLoginClick = { nav.popBackStack() })
                    }
                    composable("home") {
                        HomeScreen(
                            onLogoutClick = {
                                FirebaseAuth.getInstance().signOut()
                                nav.navigate("login") { popUpTo("home") { inclusive = true } }
                            },
                            onCategoryClick = { nav.navigate("category/$it") },
                            onProductClick = { item ->
                                nav.navigate("product/${Uri.encode(item.name)}/${item.price}/${Uri.encode(item.category)}/${Uri.encode(item.imageUrl.ifBlank { "-" })}")
                            },
                            onCartClick = { nav.navigate("cart") },
                            onMyOrdersClick = { nav.navigate("myOrders") },
                            onWishlistClick = { nav.navigate("wishlist") },
                            onAdminClick = { nav.navigate("adminOrders") },
                            cartItems = cartItems,
                            wishlistItems = wishlistItems,
                            onToggleWishlist = { item ->
                                val existing = wishlistItems.indexOfFirst { it.name == item.name }
                                if (existing >= 0) wishlistItems.removeAt(existing)
                                else wishlistItems.add(item.copy(quantity = 1))
                            }
                        )
                    }
                    composable(
                        "category/{categoryId}",
                        arguments = listOf(navArgument("categoryId") { type = NavType.StringType })
                    ) { entry ->
                        CategoryProductsScreen(
                            categoryId = entry.arguments?.getString("categoryId") ?: "",
                            onBackClick = { nav.popBackStack() },
                            onAddToCart = { cartItems.add(it) },
                            onProductClick = { item ->
                                nav.navigate("product/${Uri.encode(item.name)}/${item.price}/${Uri.encode(item.category)}/${Uri.encode(item.imageUrl.ifBlank { "-" })}")
                            },
                            wishlistItems = wishlistItems,
                            onToggleWishlist = { item ->
                                val existing = wishlistItems.indexOfFirst { it.name == item.name }
                                if (existing >= 0) wishlistItems.removeAt(existing) else wishlistItems.add(item.copy(quantity = 1))
                            }
                        )
                    }
                    composable(
                        "product/{name}/{price}/{category}/{imageUrl}",
                        arguments = listOf(
                            navArgument("name") { type = NavType.StringType },
                            navArgument("price") { type = NavType.IntType },
                            navArgument("category") { type = NavType.StringType },
                            navArgument("imageUrl") { type = NavType.StringType }
                        )
                    ) { entry ->
                        val item = CartItem(
                            name = entry.arguments?.getString("name") ?: "Product",
                            price = entry.arguments?.getInt("price") ?: 0,
                            category = entry.arguments?.getString("category") ?: "Other",
                            imageUrl = (entry.arguments?.getString("imageUrl") ?: "").let { if (it == "-") "" else it }
                        )
                        ProductDetailsScreen(
                            item = item,
                            wishlistItems = wishlistItems,
                            onBackClick = { nav.popBackStack() },
                            onAddToCart = { cartItems.add(it.copy(quantity = 1)) },
                            onToggleWishlist = { product ->
                                val existing = wishlistItems.indexOfFirst { it.name == product.name }
                                if (existing >= 0) wishlistItems.removeAt(existing)
                                else wishlistItems.add(product.copy(quantity = 1))
                            },
                            onProductClick = { product ->
                                nav.navigate("product/${Uri.encode(product.name)}/${product.price}/${Uri.encode(product.category)}/${Uri.encode(product.imageUrl.ifBlank { "-" })}")
                            }
                        )
                    }
                    composable("wishlist") {
                        WishlistScreen(
                            wishlistItems = wishlistItems,
                            onBackClick = { nav.popBackStack() },
                            onRemove = { wishlistItems.remove(it) },
                            onAddToCart = { item -> cartItems.add(item.copy(quantity = 1)) }
                        )
                    }
                    composable("cart") {
                        CartScreen(
                            cartItems = cartItems,
                            onBackClick = { nav.popBackStack() },
                            onCheckoutClick = { nav.navigate("checkout") }
                        )
                    }
                    composable("checkout") {
                        CheckoutScreen(
                            cartItems = cartItems,
                            onBackClick = { nav.popBackStack() },
                            onPlaceOrder = { details, callback ->
                                val orderedItems = cartItems.toList()
                                saveOrderToFirestore(orderedItems, details) { success, error ->
                                    if (success) {
                                        val total = orderedItems.sumOf { it.price * it.quantity }
                                        orders.add(
                                            Order(
                                                orderId = System.currentTimeMillis().toString(),
                                                items = orderedItems,
                                                address = details.address,
                                                total = total,
                                                customerId = FirebaseAuth.getInstance().currentUser?.uid ?: "",
                                                customerName = details.name,
                                                deliveryMobile = details.mobile,
                                                pinCode = details.pinCode,
                                                customerEmail = FirebaseAuth.getInstance().currentUser?.email ?: "Not available"
                                            )
                                        )
                                        cartItems.clear()
                                        nav.navigate("orderSuccess") {
                                            popUpTo("cart") { inclusive = true }
                                        }
                                    }
                                    callback(success, error)
                                }
                            }
                        )
                    }
                    composable("orderSuccess") {
                        OrderSuccessScreen(onContinueShopping = {
                            nav.navigate("home") { launchSingleTop = true }
                        })
                    }
                    composable("myOrders") {
                        val context = LocalContext.current

                        DisposableEffect(Unit) {
                            val registration = listenToOrdersFromFirestore(orders)
                            onDispose { registration?.remove() }
                        }
                        MyOrdersScreen(
                            orders = orders,
                            onBackClick = { nav.popBackStack() },
                            onCancelOrder = { order ->
                                cancelOrder(order) { success, error ->
                                    if (success) {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Order cancelled successfully",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            error ?: "Cancellation failed",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        )
                    }
                    composable("adminOrders") {
                        val adminOrders = remember { mutableStateListOf<Order>() }
                        var loadError by remember { mutableStateOf("") }
                        LaunchedEffect(Unit) {
                            loadAllOrdersForAdmin(adminOrders) { loadError = it }
                        }
                        AdminOrdersScreen(
                            orders = adminOrders,
                            loadError = loadError,
                            onBackClick = { nav.popBackStack() },
                            onStatusUpdate = { order, status, callback ->
                                updateOrderStatus(order, status) { success, error ->
                                    if (success) {
                                        val index = adminOrders.indexOfFirst {
                                            it.orderId == order.orderId && it.customerId == order.customerId
                                        }
                                        if (index >= 0) adminOrders[index] = order.copy(status = status)
                                    }
                                    callback(success, error)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LoginScreen(onSignUpClick: () -> Unit, onLoginSuccess: () -> Unit) {
    val auth = remember { FirebaseAuth.getInstance() }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    Surface(Modifier.fillMaxSize(), color = Color.White) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("🛍️", fontSize = 65.sp)
            Text("QuickKart", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Purple)
            Text("Your Shopping, Your Happiness!", color = Orange)
            Spacer(Modifier.height(30.dp))
            Text("Welcome Back!", fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Text("Login to continue shopping", color = Color.Gray)
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text("Email Address") }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true, shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text("Password") },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(if (showPassword) "Hide" else "Show")
                    }
                },
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp)
            )
            TextButton(onClick = { message = "Password recovery coming soon!" }, modifier = Modifier.align(Alignment.End)) {
                Text("Forgot Password?", color = Purple)
            }
            Button(
                onClick = {
                    when {
                        email.isBlank() -> message = "Please enter your email"
                        password.isBlank() -> message = "Please enter your password"
                        else -> {
                            message = "Logging in..."
                            auth.signInWithEmailAndPassword(email.trim(), password)
                                .addOnCompleteListener {
                                    if (it.isSuccessful) onLoginSuccess()
                                    else message = it.exception?.localizedMessage ?: "Login failed"
                                }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Orange)
            ) { Text("LOGIN", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            if (message.isNotBlank()) Text(message, color = Purple, textAlign = TextAlign.Center)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Don't have an account?")
                TextButton(onClick = onSignUpClick) { Text("Sign Up", color = Purple) }
            }
        }
    }
}

@Composable
fun RegistrationScreen(onLoginClick: () -> Unit) {
    val auth = remember { FirebaseAuth.getInstance() }
    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var mobile by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("🛍️", fontSize = 55.sp)
        Text("QuickKart", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Purple)
        Text("Create Account", fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(fullName, { fullName = it }, label = { Text("Full Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            email, { email = it }, label = { Text("Email Address") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        OutlinedTextField(
            mobile, { if (it.length <= 10 && it.all(Char::isDigit)) mobile = it },
            label = { Text("Mobile Number") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
        )
        OutlinedTextField(
            password, { password = it }, label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            confirmPassword, { confirmPassword = it }, label = { Text("Confirm Password") },
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                val error = when {
                    fullName.isBlank() -> "Please enter your full name"
                    !email.contains("@") -> "Please enter a valid email"
                    mobile.length != 10 -> "Enter a valid 10 digit mobile number"
                    password.length < 6 -> "Password must contain at least 6 characters"
                    password != confirmPassword -> "Passwords do not match"
                    else -> ""
                }
                if (error.isNotEmpty()) message = error
                else {
                    message = "Creating account..."
                    auth.createUserWithEmailAndPassword(email.trim(), password).addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            val updates = UserProfileChangeRequest.Builder().setDisplayName(fullName.trim()).build()
                            auth.currentUser?.updateProfile(updates)?.addOnCompleteListener {
                                FirebaseFirestore.getInstance().collection("users")
                                    .document(auth.currentUser!!.uid)
                                    .set(mapOf("deliveryName" to fullName.trim(), "deliveryMobile" to mobile), SetOptions.merge())
                                message = "Account created successfully! Please login."
                            }
                        } else message = task.exception?.localizedMessage ?: "Registration failed"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Orange)
        ) { Text("CREATE ACCOUNT") }
        if (message.isNotBlank()) Text(message, color = Purple, textAlign = TextAlign.Center)
        TextButton(onClick = onLoginClick) { Text("Already have an account? Login", color = Purple) }
    }
}

@Composable
fun HomeScreen(
    onLogoutClick: () -> Unit,
    onCategoryClick: (String) -> Unit,
    onProductClick: (CartItem) -> Unit,
    onCartClick: () -> Unit,
    onMyOrdersClick: () -> Unit,
    onWishlistClick: () -> Unit,
    onAdminClick: () -> Unit,
    cartItems: MutableList<CartItem>,
    wishlistItems: List<CartItem>,
    onToggleWishlist: (CartItem) -> Unit
) {
    val user = FirebaseAuth.getInstance().currentUser
    val db = remember { FirebaseFirestore.getInstance() }
    var delivery by remember {
        mutableStateOf(DeliveryDetails(name = user?.displayName.orEmpty()))
    }
    var editDelivery by remember { mutableStateOf(false) }
    var isAdmin by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var showCategories by remember { mutableStateOf(false) }
    var showComingSoon by remember { mutableStateOf("") }
    var profileName by remember { mutableStateOf(user?.displayName.orEmpty()) }
    var showProfile by remember { mutableStateOf(false) }
    var profileMessage by remember { mutableStateOf("") }

    LaunchedEffect(user?.uid) {
        val uid = user?.uid ?: return@LaunchedEffect
        db.collection("admins").document(uid).get().addOnSuccessListener { isAdmin = it.exists() }
        db.collection("users").document(uid).get().addOnSuccessListener { doc ->
            delivery = DeliveryDetails(
                name = doc.getString("deliveryName") ?: user.displayName.orEmpty(),
                mobile = doc.getString("deliveryMobile") ?: "",
                address = doc.getString("deliveryAddress") ?: "",
                pinCode = doc.getString("deliveryPinCode") ?: ""
            )
        }
    }

    val categories = listOf(
        Triple("groceries", "Groceries", "🛒"), Triple("gadgets", "Gadgets", "📱"),
        Triple("stationery", "Stationery", "✏️"), Triple("fashion", "Fashion", "👗"),
        Triple("home", "Home", "🏠"), Triple("beauty", "Beauty", "💄")
    )
    val products = listOf(
        "🍎 Apples" to "₹120 / kg", "🍌 Bananas" to "₹50 / dozen",
        "🥛 Milk" to "₹30 / packet", "🍞 Bread" to "₹40 / pack",
        "📱 Smartphone" to "₹12,999", "🎧 Earphones" to "₹799",
        "⌚ Smart Watch" to "₹1,499", "🔌 Charger" to "₹499",
        "📓 Notebook" to "₹60", "🖊️ Pen" to "₹10",
        "🎒 School Bag" to "₹599", "✏️ Pencil Set" to "₹40",
        "👕 T-Shirt" to "₹499", "👟 Shoes" to "₹999",
        "👜 Handbag" to "₹799", "🧥 Jacket" to "₹1,299",
        "🍳 Cookware Set" to "₹1,499", "🪑 Chair" to "₹1,999",
        "💡 Table Lamp" to "₹599", "🛏️ Bedsheet" to "₹699",
        "🧴 Shampoo" to "₹199", "🧼 Face Wash" to "₹149",
        "💄 Lipstick" to "₹299", "🧴 Moisturizer" to "₹249"
    )
    val filtered = products.filter { it.first.contains(search, true) }

    Column(Modifier.fillMaxSize().background(Color(0xFFF7F7FB))) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { profileName = user?.displayName.orEmpty(); showProfile = true }) {
                    Text("👤", fontSize = 25.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("QuickKart", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Purple)
                    Text("Shop everything you love", fontSize = 11.sp, color = Color.Gray)
                }
                TextButton(onClick = onWishlistClick) { Text("♡", fontSize = 28.sp, color = Orange) }
                TextButton(onClick = onCartClick) { Text("🛒 ${cartItems.size}", fontSize = 17.sp) }
            }

            OutlinedTextField(
                value = search, onValueChange = { search = it },
                placeholder = { Text("Search by product name...") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = RoundedCornerShape(15.dp), singleLine = true
            )

            Surface(Modifier.fillMaxWidth().padding(top = 14.dp).clickable { editDelivery = true }, color = Color(0xFFF0F1FA)) {
                Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("📍", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Delivering to ${delivery.name.ifBlank { "you" }}", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (delivery.address.isNotBlank()) "${delivery.address}, ${delivery.pinCode}" else "Add your delivery address",
                            fontSize = 12.sp, color = Color.Gray, maxLines = 1
                        )
                    }
                    Text("›", fontSize = 25.sp, color = Purple)
                }
            }

            Text("Shop by Category", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Purple)
            categories.chunked(3).forEach { rowItems ->
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 5.dp)) {
                    rowItems.forEach { item ->
                        Column(Modifier.width(112.dp).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Card(
                                onClick = { onCategoryClick(item.first) },
                                modifier = Modifier.size(82.dp),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFFE8ECFF))
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(item.third, fontSize = 35.sp)
                                }
                            }
                            Text(item.second, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            HorizontalDivider()
            Text("Popular Products", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Purple)
            Text("Top picks for you", Modifier.padding(start = 16.dp, bottom = 10.dp), fontSize = 12.sp, color = Color.Gray)
            // Flipkart-style product tiles with wishlist heart on every popular product.
            filtered.chunked(2).forEach { productRow ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    productRow.forEach { product ->
                        val price = product.second.filter(Char::isDigit).toIntOrNull() ?: 0
                        val saved = wishlistItems.any { it.name == product.first }
                        Card(
                            Modifier.weight(1f).padding(bottom = 10.dp).clickable {
                                onProductClick(CartItem(product.first, price, category = "Popular Products"))
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Box(
                                    Modifier.fillMaxWidth().height(132.dp).background(Color(0xFFF4F6FA)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(product.first.substringBefore(" "), fontSize = 58.sp)
                                    TextButton(
                                        onClick = { onToggleWishlist(CartItem(product.first, price, category = "Popular Products")) },
                                        modifier = Modifier.align(Alignment.TopEnd),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(if (saved) "♥" else "♡", fontSize = 25.sp, color = if (saved) Color.Red else Color.DarkGray)
                                    }
                                }
                                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(product.first.substringAfter(" "), fontWeight = FontWeight.Medium, maxLines = 2, minLines = 2, fontSize = 14.sp)
                                    Text("★ 4.2 | Popular choice", color = Color(0xFF388E3C), fontSize = 11.sp)
                                    Text(product.second, color = Color(0xFF212121), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                    Button(
                                        onClick = { cartItems.add(CartItem(product.first, price, category = "Popular Products")) },
                                        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                                        shape = RoundedCornerShape(7.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC107), contentColor = Color.Black),
                                        contentPadding = PaddingValues(vertical = 7.dp)
                                    ) { Text("ADD TO CART", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }
                    if (productRow.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (filtered.isEmpty()) Text("No products found", Modifier.padding(20.dp), color = Color.Gray)
            if (isAdmin) OutlinedButton(onClick = onAdminClick, Modifier.fillMaxWidth().padding(16.dp)) {
                Text("🛠 Admin - Manage Orders")
            }
            TextButton(onClick = onLogoutClick, Modifier.fillMaxWidth()) { Text("Logout", color = Orange) }
        }

        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("⌂", fontSize = 25.sp, color = Purple); Text("Home", fontSize = 11.sp)
            }
            TextButton(onClick = { showCategories = true }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("▦", fontSize = 24.sp); Text("Categories", fontSize = 11.sp) }
            }
            TextButton(onClick = { showComingSoon = "Mall" }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("✧", fontSize = 24.sp); Text("Mall", fontSize = 11.sp) }
            }
            TextButton(onClick = { showComingSoon = "Video Finds" }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("▷", fontSize = 24.sp); Text("Video Finds", fontSize = 11.sp) }
            }
            TextButton(onClick = onMyOrdersClick) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("▢", fontSize = 24.sp); Text("My Orders", fontSize = 11.sp) }
            }
        }
    }

    if (editDelivery) {
        DeliveryDetailsDialog(
            initial = delivery,
            onDismiss = { editDelivery = false },
            onSave = { updated, callback ->
                val uid = user?.uid
                if (uid == null) callback(false, "Please login again.")
                else {
                    val data = mapOf(
                        "deliveryName" to updated.name.trim(),
                        "deliveryMobile" to updated.mobile,
                        "deliveryAddress" to updated.address.trim(),
                        "deliveryPinCode" to updated.pinCode
                    )
                    db.collection("users").document(uid).set(data, SetOptions.merge())
                        .addOnSuccessListener {
                            delivery = updated.copy(name = updated.name.trim(), address = updated.address.trim())
                            val profileUpdates = UserProfileChangeRequest.Builder().setDisplayName(updated.name.trim()).build()
                            user.updateProfile(profileUpdates).addOnCompleteListener { callback(true, null) }
                        }
                        .addOnFailureListener { callback(false, it.localizedMessage ?: "Save failed") }
                }
            }
        )
    }

    if (showProfile) {
        AlertDialog(
            onDismissRequest = { showProfile = false },
            title = { Text("Update Profile Name") },
            text = {
                Column {
                    OutlinedTextField(profileName, { profileName = it }, label = { Text("Your name") })
                    if (profileMessage.isNotBlank()) Text(profileMessage, color = Color.Red)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val current = FirebaseAuth.getInstance().currentUser
                    if (profileName.isBlank()) profileMessage = "Enter your name"
                    else if (current != null) {
                        current.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(profileName.trim()).build())
                            .addOnSuccessListener {
                                db.collection("users").document(current.uid)
                                    .set(mapOf("deliveryName" to profileName.trim()), SetOptions.merge())
                                delivery = delivery.copy(name = profileName.trim())
                                showProfile = false
                            }
                            .addOnFailureListener { profileMessage = it.localizedMessage ?: "Update failed" }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showProfile = false }) { Text("Cancel") } }
        )
    }

    if (showCategories) {
        AlertDialog(
            onDismissRequest = { showCategories = false },
            title = { Text("All Categories") },
            text = {
                Column {
                    categories.forEach { item ->
                        TextButton(onClick = { showCategories = false; onCategoryClick(item.first) }, Modifier.fillMaxWidth()) {
                            Text("${item.third} ${item.second}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCategories = false }) { Text("Close") } }
        )
    }
    if (showComingSoon.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showComingSoon = "" },
            title = { Text(showComingSoon) },
            text = { Text("$showComingSoon feature is coming soon!") },
            confirmButton = { TextButton(onClick = { showComingSoon = "" }) { Text("OK") } }
        )
    }
}

@Composable
fun DeliveryDetailsDialog(
    initial: DeliveryDetails,
    onDismiss: () -> Unit,
    onSave: (DeliveryDetails, (Boolean, String?) -> Unit) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial.name) }
    var mobile by remember(initial) { mutableStateOf(initial.mobile) }
    var address by remember(initial) { mutableStateOf(initial.address) }
    var pin by remember(initial) { mutableStateOf(initial.pinCode) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Delivery Details") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Customer Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(
                    mobile, { if (it.length <= 10 && it.all(Char::isDigit)) mobile = it },
                    label = { Text("Mobile Number") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true
                )
                OutlinedTextField(address, { address = it }, label = { Text("Full Delivery Address") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(
                    pin, { if (it.length <= 6 && it.all(Char::isDigit)) pin = it },
                    label = { Text("PIN Code") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true
                )
                if (error.isNotBlank()) Text(error, color = Color.Red)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    when {
                        name.isBlank() -> error = "Enter customer name"
                        mobile.length != 10 -> error = "Enter a valid 10 digit mobile number"
                        address.isBlank() -> error = "Enter full delivery address"
                        pin.length != 6 -> error = "Enter a valid 6 digit PIN code"
                        else -> {
                            saving = true
                            error = ""
                            onSave(DeliveryDetails(name, mobile, address, pin)) { success, message ->
                                saving = false
                                if (success) onDismiss() else error = message ?: "Could not save details"
                            }
                        }
                    }
                }
            ) { Text(if (saving) "Saving..." else "Save Details") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ProductDetailsScreen(
    item: CartItem,
    wishlistItems: List<CartItem>,
    onBackClick: () -> Unit,
    onAddToCart: (CartItem) -> Unit,
    onToggleWishlist: (CartItem) -> Unit,
    onProductClick: (CartItem) -> Unit
) {
    val saved = wishlistItems.any { it.name == item.name }
    val related = when {
        item.category == "Popular Products" -> when {
            item.name.contains("Apple", true) || item.name.contains("Banana", true) || item.name.contains("Milk", true) || item.name.contains("Bread", true) -> listOf(
                "🍊 Oranges" to 80, "🥭 Mangoes" to 100, "🥛 Curd" to 35, "🧈 Butter" to 55,
                "🥕 Carrots" to 40, "🧅 Onions" to 35
            )
            item.name.contains("Smartphone", true) || item.name.contains("Earphones", true) || item.name.contains("Watch", true) || item.name.contains("Charger", true) -> listOf(
                "📱 Android Smartphone" to 10999, "🎧 Wireless Earbuds" to 999, "⌚ Fitness Smart Watch" to 1299,
                "🔌 Fast Charger" to 399, "🎧 Bluetooth Headphones" to 1499
            )
            item.name.contains("Notebook", true) || item.name.contains("Pen", true) || item.name.contains("Bag", true) || item.name.contains("Pencil", true) -> listOf(
                "📓 Long Notebook" to 70, "🖊️ Blue Gel Pen Set" to 50, "🎒 College Backpack" to 699,
                "✏️ Colour Pencil Set" to 120, "📒 Drawing Book" to 80
            )
            item.name.contains("T-Shirt", true) || item.name.contains("Shoes", true) || item.name.contains("Handbag", true) || item.name.contains("Jacket", true) -> listOf(
                "👗 Casual Dress" to 699, "👚 Cotton Top" to 399, "🧣 Printed Dupatta" to 299,
                "👖 Cotton Leggings" to 349, "👜 Sling Handbag" to 599
            )
            item.name.contains("Cookware", true) || item.name.contains("Chair", true) || item.name.contains("Lamp", true) || item.name.contains("Bedsheet", true) -> listOf(
                "🍳 Frying Pan" to 499, "🪑 Dining Chair" to 1799, "💡 LED Table Lamp" to 499,
                "🛏️ Cotton Bedsheet Set" to 799, "🧺 Storage Organizer" to 399
            )
            item.name.contains("Shampoo", true) || item.name.contains("Face Wash", true) || item.name.contains("Lipstick", true) || item.name.contains("Moisturizer", true) -> listOf(
                "🧴 Daily Shampoo" to 199, "🧼 Gentle Face Wash" to 179, "💄 Matte Lipstick" to 299,
                "🧴 Daily Moisturizer" to 249, "☀️ Sunscreen SPF 50" to 299
            )
            else -> listOf("🛍️ Daily Essentials Pack" to 199, "🎁 Value Combo Pack" to 299)
        }
        item.category == "fashion" -> listOf("Printed Kurti" to 599, "Cotton Top" to 399, "Casual Dress" to 699, "Designer Dupatta" to 499, "Cotton Leggings" to 349)
        item.category == "groceries" -> listOf("Fresh Fruits Pack" to 149, "Daily Milk Pack" to 60, "Whole Wheat Bread" to 45, "Fresh Vegetables Pack" to 99, "Curd Pack" to 35)
        item.category == "gadgets" -> listOf("Wireless Earbuds" to 999, "Smart Watch" to 1499, "Fast Charger" to 499, "Bluetooth Headphones" to 1299, "Power Bank" to 899)
        item.category == "stationery" -> listOf("Classmate Notebook" to 60, "Blue Gel Pen Set" to 50, "Drawing Book" to 80, "Colour Pencil Set" to 120, "College Notebook Pack" to 150)
        item.category == "home" -> listOf("Table Lamp" to 599, "Cookware Set" to 1499, "Bedsheet Set" to 699, "Storage Organizer" to 399, "Frying Pan" to 499)
        item.category == "beauty" -> listOf("Face Wash" to 199, "Daily Moisturizer" to 249, "Shampoo" to 199, "Sunscreen" to 299, "Conditioner" to 179)
        else -> listOf("Daily Essentials Pack" to 199, "Value Combo Pack" to 299)
    }.filterNot { it.first.equals(item.name, true) }

    Column(Modifier.fillMaxSize().background(Color(0xFFF7F7FB))) {
        Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBackClick) { Text("← Back", color = Orange) }
            Text("Product Details", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Purple)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp)) {
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    if (item.imageUrl.isNotBlank()) {
                        AsyncImage(model = item.imageUrl, contentDescription = item.name,
                            modifier = Modifier.fillMaxWidth().height(270.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Fit)
                    } else {
                        Box(Modifier.fillMaxWidth().height(220.dp).background(Color(0xFFF1F3F6)), contentAlignment = Alignment.Center) {
                            Text(item.name.substringBefore(" "), fontSize = 72.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(item.name, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color(0xFF212121))
                    Text("₹${item.price}", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Orange)
                    Text("Inclusive of all taxes", fontSize = 12.sp, color = Color.Gray)
                    Spacer(Modifier.height(12.dp))
                    Text("Product Description", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("A quality ${item.name.lowercase()} selected for your everyday needs. Check the product details before adding it to your cart.",
                        color = Color.DarkGray, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { onToggleWishlist(item) }, modifier = Modifier.weight(1f)) {
                            Text(if (saved) "♥ Wishlisted" else "♡ Wishlist", color = Orange)
                        }
                        Button(onClick = { onAddToCart(item) }, modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC107), contentColor = Color.Black)) {
                            Text("ADD TO CART", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("Similar Products", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Purple)
            Text("You may also like these", fontSize = 12.sp, color = Color.Gray)
            related.chunked(2).forEach { rowItems ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowItems.forEach { relatedProduct ->
                        Card(Modifier.weight(1f).padding(top = 10.dp).clickable {
                            onProductClick(CartItem(relatedProduct.first, relatedProduct.second, category = item.category))
                        }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Box(Modifier.fillMaxWidth().height(90.dp).background(Color(0xFFF1F3F6)), contentAlignment = Alignment.Center) {
                                    Text(relatedProduct.first.substringBefore(" "), fontSize = 42.sp)
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(relatedProduct.first, fontWeight = FontWeight.Medium, minLines = 2)
                                Text("₹${relatedProduct.second}", color = Orange, fontWeight = FontWeight.Bold)
                                Text("View Product ›", color = Color(0xFF2874F0), fontSize = 12.sp)
                            }
                        }
                    }
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Keep exploring more products", color = Color.Gray, fontSize = 12.sp)
        }
    }
}

@Composable
fun CategoryProductsScreen(
    categoryId: String,
    onBackClick: () -> Unit,
    onAddToCart: (CartItem) -> Unit,
    onProductClick: (CartItem) -> Unit,
    wishlistItems: List<CartItem>,
    onToggleWishlist: (CartItem) -> Unit
) {
    var selectedSubcategory by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf("") }

    val subcategories = when (categoryId) {
        "fashion" -> listOf("Kurtis", "Sarees", "Dresses", "Tops", "Leggings", "Dupattas")
        "groceries" -> listOf("Fruits", "Vegetables", "Dairy", "Bakery")
        "gadgets" -> listOf("Mobiles", "Earphones", "Smart Watches", "Chargers")
        "stationery" -> listOf("Notebooks", "Pens", "School Bags", "Pencil Sets")
        "home" -> listOf("Cookware", "Furniture", "Lighting", "Bedding")
        "beauty" -> listOf("Hair Care", "Face Care", "Makeup", "Skin Care")
        else -> emptyList()
    }

    val categoryName = when (categoryId) {
        "fashion" -> "👗 Fashion"
        "groceries" -> "🛒 Groceries"
        "gadgets" -> "📱 Gadgets"
        "stationery" -> "✏️ Stationery"
        "home" -> "🏠 Home & Kitchen"
        "beauty" -> "💄 Beauty & Personal Care"
        else -> "Products"
    }

    val typeMap: Map<String, List<String>> = mapOf(
        "Kurtis" to listOf("Printed Kurtis", "Anarkali Kurtis", "Cotton Kurtis", "Designer Kurtis"),
        "Sarees" to listOf("Silk Sarees", "Cotton Sarees", "Printed Sarees", "Designer Sarees"),
        "Dresses" to listOf("Floral Dresses", "Maxi Dresses", "Casual Dresses", "Party Wear Dresses"),
        "Tops" to listOf("Casual Tops", "Printed Tops", "Crop Tops", "Designer Tops"),
        "Leggings" to listOf("Cotton Leggings", "Ankle Leggings", "Printed Leggings"),
        "Dupattas" to listOf("Cotton Dupattas", "Printed Dupattas", "Designer Dupattas"),

        "Fruits" to listOf("Apples", "Bananas", "Oranges", "Mangoes"),
        "Vegetables" to listOf("Tomatoes", "Potatoes", "Onions", "Carrots"),
        "Dairy" to listOf("Milk", "Curd", "Butter", "Cheese"),
        "Bakery" to listOf("Bread", "Cakes", "Biscuits", "Buns"),

        "Mobiles" to listOf("Android Mobiles", "Smartphones", "Budget Mobiles"),
        "Earphones" to listOf("Wired Earphones", "Wireless Earbuds", "Headphones"),
        "Smart Watches" to listOf("Fitness Watches", "Bluetooth Watches"),
        "Chargers" to listOf("Fast Chargers", "USB Chargers", "Wireless Chargers"),

        "Notebooks" to listOf("Long Notebooks", "Small Notebooks", "Drawing Books"),
        "Pens" to listOf("Blue Pens", "Black Pens", "Gel Pens"),
        "School Bags" to listOf("Kids Bags", "College Bags", "Travel Bags"),
        "Pencil Sets" to listOf("Colour Pencils", "Drawing Pencils", "Pencil Kits"),

        "Cookware" to listOf("Cookware Sets", "Frying Pans", "Pressure Cookers"),
        "Furniture" to listOf("Chairs", "Tables", "Storage Units"),
        "Lighting" to listOf("Table Lamps", "LED Lights", "Decorative Lights"),
        "Bedding" to listOf("Bedsheets", "Pillow Covers", "Blankets"),

        "Hair Care" to listOf("Shampoos", "Conditioners", "Hair Oils"),
        "Face Care" to listOf("Face Wash", "Face Creams", "Face Serums"),
        "Makeup" to listOf("Lipsticks", "Foundations", "Kajal"),
        "Skin Care" to listOf("Moisturizers", "Sunscreens", "Body Lotions")
    )

    val productTypes: List<String> = typeMap[selectedSubcategory] ?: emptyList()

    val productPrice = when (categoryId) {
        "fashion" -> 499
        "groceries" -> 100
        "gadgets" -> 799
        "stationery" -> 60
        "home" -> 599
        "beauty" -> 199
        else -> 299
    }

    // 20 product names for Dresses and Tops
    val productNamesByType = mapOf(
        "Floral Dresses" to listOf(
            "Pink Rose Floral Dress", "Blue Garden Floral Dress",
            "Yellow Daisy Summer Dress", "White Blossom Midi Dress",
            "Red Rose Printed Dress", "Purple Flower Maxi Dress",
            "Green Leaf Floral Dress", "Peach Floral Cotton Dress",
            "Lavender Bloom Dress", "Black Floral Party Dress",
            "Pink Tulip Midi Dress", "Blue Daisy Casual Dress",
            "Orange Floral Summer Dress", "White Rose Maxi Dress",
            "Green Garden Midi Dress", "Maroon Floral Dress",
            "Sky Blue Blossom Dress", "Peach Rose Summer Dress",
            "Purple Garden Midi Dress", "Yellow Floral Maxi Dress"
        ),
        "Maxi Dresses" to listOf(
            "Black Elegant Maxi Dress", "Blue Printed Maxi Dress",
            "Pink Party Maxi Dress", "Green Casual Maxi Dress",
            "White Long Maxi Dress", "Maroon Elegant Maxi Dress",
            "Lavender Summer Maxi Dress", "Red Evening Maxi Dress",
            "Yellow Cotton Maxi Dress", "Navy Blue Maxi Dress",
            "Peach Pleated Maxi Dress", "Purple Printed Maxi Dress",
            "Floral Long Maxi Dress", "Black Party Wear Maxi",
            "Sky Blue Maxi Dress", "Pink Ruffle Maxi Dress",
            "White Elegant Maxi Dress", "Green Ankle Length Maxi",
            "Brown Casual Maxi Dress", "Red Floral Maxi Dress"
        ),
        "Casual Dresses" to listOf(
            "Pink Everyday Dress", "Blue Cotton Casual Dress",
            "Black Simple Dress", "Yellow Summer Casual Dress",
            "White Short Casual Dress", "Green Daily Wear Dress",
            "Peach A-Line Dress", "Purple Cotton Dress",
            "Red Casual Midi Dress", "Navy Blue Everyday Dress",
            "Striped Casual Dress", "Denim Style Dress",
            "Floral Day Dress", "Brown Casual Dress",
            "Sky Blue Cotton Dress", "Printed Summer Dress",
            "Lavender Casual Dress", "Green A-Line Dress",
            "White Everyday Midi Dress", "Maroon Casual Dress"
        ),
        "Party Wear Dresses" to listOf(
            "Black Sequin Party Dress", "Red Evening Party Dress",
            "Gold Shimmer Dress", "Pink Satin Party Dress",
            "Blue Elegant Party Dress", "Maroon Glamour Dress",
            "Silver Party Wear Dress", "Purple Evening Dress",
            "Green Satin Party Dress", "White Cocktail Dress",
            "Black Ruffle Party Dress", "Rose Gold Party Dress",
            "Navy Blue Evening Dress", "Peach Party Wear Dress",
            "Red Sequin Midi Dress", "Lavender Party Dress",
            "Emerald Green Party Dress", "Pink Glitter Dress",
            "Wine Color Evening Dress", "Royal Blue Party Dress"
        ),
        "Casual Tops" to listOf(
            "White Everyday Top", "Black Basic Top", "Pink Casual Top",
            "Blue Cotton Top", "Yellow Summer Top", "Green Everyday Top",
            "Peach Round Neck Top", "Lavender Casual Top", "Red Basic Top",
            "Striped Casual Top", "Navy Blue Top", "Beige Cotton Top",
            "Brown Everyday Top", "Sky Blue Casual Top",
            "Printed Round Neck Top", "Grey Basic Top", "Floral Casual Top",
            "Maroon Cotton Top", "White Sleeve Top", "Purple Casual Top"
        ),
        "Printed Tops" to listOf(
            "Pink Floral Printed Top", "Blue Abstract Print Top",
            "Yellow Daisy Print Top", "Black Geometric Print Top",
            "White Leaf Print Top", "Red Floral Print Top",
            "Green Botanical Print Top", "Purple Printed Top",
            "Orange Pattern Top", "Blue Striped Print Top",
            "Peach Flower Print Top", "Black Polka Dot Top",
            "Pink Graphic Print Top", "Multicolor Printed Top",
            "Brown Abstract Top", "Lavender Floral Top",
            "Navy Printed Top", "White Graphic Top",
            "Green Printed Cotton Top", "Red Pattern Top"
        ),
        "Crop Tops" to listOf(
            "Black Basic Crop Top", "White Ribbed Crop Top",
            "Pink Casual Crop Top", "Blue Denim Crop Top",
            "Yellow Summer Crop Top", "Green Square Neck Crop Top",
            "Red Sleeveless Crop Top", "Lavender Crop Top",
            "Striped Crop Top", "Floral Crop Top", "Brown Ribbed Crop Top",
            "Peach Puff Sleeve Crop Top", "Navy Blue Crop Top",
            "White Printed Crop Top", "Black Halter Crop Top",
            "Purple Casual Crop Top", "Grey Basic Crop Top",
            "Pink Graphic Crop Top", "Blue Cotton Crop Top",
            "Green Printed Crop Top"
        ),
        "Designer Tops" to listOf(
            "Black Designer Party Top", "White Embroidered Top",
            "Pink Ruffle Designer Top", "Blue Satin Designer Top",
            "Gold Shimmer Top", "Green Embellished Top",
            "Red Designer Blouse Top", "Purple Elegant Top",
            "Peach Bow Designer Top", "Navy Blue Satin Top",
            "Black Lace Detail Top", "White Pearl Designer Top",
            "Maroon Party Top", "Lavender Pleated Top",
            "Silver Shimmer Designer Top", "Pink Embroidered Top",
            "Emerald Green Designer Top", "Beige Elegant Top",
            "Blue Ruffle Designer Top", "Red Satin Party Top"
        ),
        "Cotton Leggings" to listOf("Black Cotton Leggings", "White Cotton Leggings", "Navy Blue Cotton Leggings"),
        "Ankle Leggings" to listOf("Black Ankle Leggings", "Blue Ankle Leggings", "Brown Ankle Leggings"),
        "Printed Leggings" to listOf("Floral Printed Leggings", "Blue Printed Leggings", "Maroon Printed Leggings"),
        "Cotton Dupattas" to listOf("White Cotton Dupatta", "Yellow Cotton Dupatta", "Pink Cotton Dupatta"),
        "Printed Dupattas" to listOf("Floral Printed Dupatta", "Blue Printed Dupatta", "Multicolor Printed Dupatta"),
        "Designer Dupattas" to listOf("Embroidered Designer Dupatta", "Silk Border Dupatta", "Party Wear Dupatta"),
        "Milk" to listOf("Fresh Cow Milk", "Pasteurized Toned Milk", "Full Cream Milk"),
        "Curd" to listOf("Plain Fresh Curd", "Thick Set Curd", "Family Pack Curd"),
        "Butter" to listOf("Salted Butter", "Unsalted Butter", "Creamy Table Butter"),
        "Cheese" to listOf("Cheese Slices", "Cheddar Cheese Block", "Mozzarella Cheese"),
        "Bread" to listOf("White Sandwich Bread", "Whole Wheat Bread", "Milk Bread"),
        "Cakes" to listOf("Chocolate Cake", "Vanilla Cream Cake", "Strawberry Cake"),
        "Biscuits" to listOf("Butter Biscuits", "Chocolate Biscuits", "Digestive Biscuits"),
        "Buns" to listOf("Burger Buns", "Pav Buns", "Sweet Bakery Buns"),
        "Onions" to listOf("Red Onions", "Small Sambar Onions", "White Onions")
    )

    val priceByType = mapOf(
        "Floral Dresses" to 699,
        "Maxi Dresses" to 799,
        "Casual Dresses" to 599,
        "Party Wear Dresses" to 1299,
        "Casual Tops" to 349,
        "Printed Tops" to 449,
        "Crop Tops" to 399,
        "Designer Tops" to 749
    )

    val productsByType = productNamesByType.mapValues { (type, names) ->
        names.mapIndexed { index, name ->
            name to ((priceByType[type] ?: productPrice) + index * 25)
        }
    }

    // Three separate image URLs for every product type
    val imageUrlsByType = mapOf(

        // KURTIS
        "Printed Kurtis" to listOf(
            "https://yanchi.in/cdn/shop/files/pure-fine-cotton-print-kurti-622441.jpg?v=1750161548",
            "https://www.gillkart.com/cdn/shop/files/dqdtu_512.webp?v=1732266363&width=1200",
            "https://www.cottoncurio.com/cdn/shop/files/IMG_9859.jpg?v=1755275707&width=1000"
        ),
        "Anarkali Kurtis" to listOf(
            "https://yashgallery.com/cdn/shop/files/1_eae465dc-b91f-47d1-adcc-6e66bd9d732e.jpg?v=1752068188&width=1445",
            "https://trendia.co/cdn/shop/files/M_T08348_201_20_4_6f4afdc7-c2b5-48b3-ac12-c51cba48a730.jpg?v=1718337910",
            "https://lablerahulsingh.com/cdn/shop/files/ANARKALI_47.jpg?v=1752256173"
        ),
        "Cotton Kurtis" to listOf(
            "https://kalanjali.com/cdn/shop/products/F22ANPANLK127_2.jpg?v=1743384721",
            "https://aaronee.com/cdn/shop/files/Pure_Cotton_Kurtis_1.jpg?v=1734960079&width=832",
            "https://indianprincess.in/cdn/shop/files/CH7_0563.jpg?v=1727155030&width=1946"
        ),
        "Designer Kurtis" to listOf(
            "https://docket.kartmax.in/sites/9s145MyZrWdIAwpU0JYS/product-images/beige_embroidered_and_sequins_work_silk_kurti_1768215712_AS3560572.jpg",
            "https://textile-export.b-cdn.net/images/800/20230424/1682329016915865407-WhatsApp%20Image%202023-04-24%20at%201.29.37%20PM%20%282%29.jpeg",
            "https://www.mustardfashion.com/cdn/shop/files/blue-kurti-long-for-women.jpg"
        ),

        // SAREES
        "Silk Sarees" to listOf(
            "https://cdn.shopify.com/s/files/1/0902/3202/files/91A160-_355-DSC_1349.jpg?v=1684691119",
            "https://us.koskii.com/cdn/shop/files/koskii-red-zariwork-georgette-designer-saree-saus0034604_red_1_1.jpg?v=1729876351&width=1080",
            "https://img.perniaspopupshop.com/catalog/product/r/u/RUNC0224112_1.jpg?impolicy=detailimageprod"
        ),
        "Cotton Sarees" to listOf(
            "https://goswadeshi.in/cdn/shop/files/gcmomocosa32-_282_29.jpg?v=1690540527",
            "https://www.blocksofindia.com/cdn/shop/files/1_5f53e059-9f4a-4d63-b7df-908f7f5faee1_1200x1200.jpg?v=1689940990",
            "https://www.blocksofindia.com/cdn/shop/files/3_0cb91364-7def-4b8b-b52a-0486e7a4cf01_1200x1200.jpg?v=1689939451"
        ),
        "Printed Sarees" to listOf(
            "https://img.tatacliq.com/images/i24/437Wx649H/MP000000026753900_437Wx649H_202505271623371.jpeg",
            "https://craftsmoda.com/cdn/shop/files/WhatsAppImage2023-10-04at15.39.25.jpg?v=1724331200",
            "https://static.wixstatic.com/media/532dde_6ad02d63067f4eea990b58c8be724768~mv2.png/v1/fill/w_480%2Ch_452%2Cal_c%2Cq_85%2Cusm_0.66_1.00_0.01%2Cenc_avif%2Cquality_auto/532dde_6ad02d63067f4eea990b58c8be724768~mv2.png"
        ),
        "Designer Sarees" to listOf(
            "https://www.coutureyard.com/cdn/shop/products/Outfit811.jpg?v=1710754063&width=2048",
            "https://us.koskii.com/cdn/shop/files/koskii-red-zariwork-georgette-designer-saree-saus0034604_red_1_1.jpg?v=1729876351&width=1080",
            "https://img.perniaspopupshop.com/catalog/product/r/u/RUNC0224112_1.jpg?impolicy=detailimageprod"
        ),

        // DRESSES
        "Floral Dresses" to listOf(
            "https://images.unsplash.com/photo-1515372039744-b8f02a3ae446?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1490481651871-ab68de25d43d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1483985988355-763728e1935b?auto=format&fit=crop&w=500&q=80"
        ),
        "Maxi Dresses" to listOf(
            "https://images.unsplash.com/photo-1566174053879-31528523f8ae?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1595777457583-95e059d581b8?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1539109136881-3be0616acf4b?auto=format&fit=crop&w=500&q=80"
        ),
        "Casual Dresses" to listOf(
            "https://images.unsplash.com/photo-1515372039744-b8f02a3ae446?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1490481651871-ab68de25d43d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1529139574466-a303027c1d8b?auto=format&fit=crop&w=500&q=80"
        ),
        "Party Wear Dresses" to listOf(
            "https://images.unsplash.com/photo-1566174053879-31528523f8ae?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1595777457583-95e059d581b8?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1539008835657-9e8e9680c956?auto=format&fit=crop&w=500&q=80"
        ),

        // TOPS
        "Casual Tops" to listOf(
            "https://images.unsplash.com/photo-1551488831-00ddcb6c6bd3?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1564257577-1a5f7f5f9e9b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1503342217505-b0a15ec3261c?auto=format&fit=crop&w=500&q=80"
        ),
        "Printed Tops" to listOf(
            "https://images.unsplash.com/photo-1525507119028-ed4c629a60a3?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1551163943-3f6a855d1153?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1503342217505-b0a15ec3261c?auto=format&fit=crop&w=500&q=80"
        ),
        "Crop Tops" to listOf(
            "https://images.unsplash.com/photo-1529139574466-a303027c1d8b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1525507119028-ed4c629a60a3?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1551488831-00ddcb6c6bd3?auto=format&fit=crop&w=500&q=80"
        ),
        "Designer Tops" to listOf(
            "https://images.unsplash.com/photo-1539109136881-3be0616acf4b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1483985988355-763728e1935b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1551163943-3f6a855d1153?auto=format&fit=crop&w=500&q=80"
        ),

        // LEGGINGS - actual leggings product photos (not tops/co-ord sets)
        "Cotton Leggings" to listOf(
            "https://i5.walmartimages.com/seo/A2Y-Women-s-Cotton-Stretchy-High-Waist-Leggings-Black-S_f9fd0b71-db80-4e14-9cdd-2b6b8ed322c4.1281d2782d5db700e456d83940155fa3.jpeg?odnBg=FFFFFF&odnHeight=640&odnWidth=640",
            "https://assetscdn1.paytm.com/images/catalog/product/A/AP/APPLILI-ULTRA-SLILI101201137CCC172/1562968410442_0..jpg",
            "https://www.jiomart.com/images/product/500x630/rvnlpbbgog/ngt-black-navy-blue-beige-ankle-length-legging-for-women-combo-of-3-xl-product-images-rvnlpbbgog-0-202211021545.jpg"
        ),
        "Ankle Leggings" to listOf(
            "https://images-static.nykaa.com/media/catalog/product/3/f/3f29f07NYAT076_Peacoat_01.jpg?tr=w-500",
            "https://assets.myntassets.com/h_200%2Cw_200%2Cc_fill%2Cg_auto/h_1440%2Cq_100%2Cw_1080/v1/assets/images/22030898/2023/2/18/6c7aedcd-8993-4b39-b4f9-39c35273d3bb1676700506701WomenBlackDarkSkinCottonLycraLegging1.jpg",
            "https://images-static.nykaa.com/media/catalog/product/6/1/619f8c7nyat076-frenchnavy-01.jpg"
        ),
        "Printed Leggings" to listOf(
            "https://levin.com.bd/cdn/shop/files/web-7_6449fe1e-eb78-4732-9602-c275db9a3a7e.jpg?v=1744712049&width=1200",
            "https://img.ltwebstatic.com/v4/j/pi/2025/10/22/f3/17611261350539d6a57332655282ee9962f9e564a_thumbnail_405x552.webp",
            "https://assetscdn1.paytm.com/images/catalog/product/A/AP/APPLILI-ULTRA-SLILI101201137CCC172/1562968410442_0..jpg"
        ),

        // DUPATTAS - actual dupatta/scarf fabric photos (not sarees)
        "Cotton Dupattas" to listOf(
            "https://www.indiascarves.com/cdn/shop/files/ISSHCM009c_a8a1aebb-4baa-4304-8211-3a094af99f0e_1200x1200.jpg?v=1719311890",
            "https://www.leheriya.com/cdn/shop/files/mangalgiri-south-cotton-dupatta-872357_1024x.jpg?v=1749500813",
            "https://www.thestreetpal.com/cdn/shop/files/Bagru_Hand_Block_printed_Dupattas_31_23ee3189-b6df-4d30-bf96-4e433ea5b7ce.jpg?v=1745847977&width=1946"
        ),
        "Printed Dupattas" to listOf(
            "https://rukminim2.flixcart.com/image/640/661/xif0q/dupatta/y/p/1/2-meters-5-falguni-print-5-baby-pink-matching-1-new-nakoda-original-imahf5wwrh6ugrqk.jpeg?q=60",
            "https://shop.gaatha.com/image/catalog/Saath/01-cotton-patola-dupatta-%283%29.jpg",
            "https://www.indiascarves.com/cdn/shop/files/ISSHCM009c_a8a1aebb-4baa-4304-8211-3a094af99f0e_1200x1200.jpg?v=1719311890"
        ),
        "Designer Dupattas" to listOf(
            "https://i.etsystatic.com/44263932/r/il/dcd31f/6358124148/il_fullxfull.6358124148_ngrg.jpg",
            "https://goswadeshi.in/cdn/shop/files/1668__1.jpg?v=1727416838",
            "https://www.thestreetpal.com/cdn/shop/files/Bagru_Hand_Block_printed_Dupattas_31_23ee3189-b6df-4d30-bf96-4e433ea5b7ce.jpg?v=1745847977&width=1946"
        ),

        // GROCERIES
        "Apples" to listOf(
            "https://images.unsplash.com/photo-1560806887-1e4cd0b6cbd6?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1570913149827-d2ac84ab3f9a?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1568702846914-96b305d2aaeb?auto=format&fit=crop&w=500&q=80"
        ),
        "Bananas" to listOf(
            "https://images.unsplash.com/photo-1571771894821-ce9b6c11b08e?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1603833665858-e61d17a86224?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1528825871115-3581a5387919?auto=format&fit=crop&w=500&q=80"
        ),
        "Oranges" to listOf(
            "https://images.unsplash.com/photo-1547514701-42782101795e?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1580052614034-c55d20bfee3b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1611080626919-7cf5a9dbab5b?auto=format&fit=crop&w=500&q=80"
        ),
        "Mangoes" to listOf(
            "https://images.unsplash.com/photo-1553279768-865429fa0078?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1605027990121-3b4c4e7a7c7b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1623930370797-7c4c5f1b4c7b?auto=format&fit=crop&w=500&q=80"
        ),
        "Tomatoes" to listOf(
            "https://images.unsplash.com/photo-1546094096-0df4bcaaa337?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1592924357228-91a4daadcfea?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1561136594-7f68413baa99?auto=format&fit=crop&w=500&q=80"
        ),
        "Potatoes" to listOf(
            "https://images.unsplash.com/photo-1518977676601-b53f82aba655?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1590165482129-1b8b27698780?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1508313880080-c4bef0730395?auto=format&fit=crop&w=500&q=80"
        ),
        "Onions" to listOf(
            "https://images.unsplash.com/photo-1508747703725-719777637510?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1618512496248-a07fe83aa8cb?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/31/RpgvvtYAQeqAIs1knERU_vegetables.jpg?auto=format&fit=crop&fm=jpg&ixid=NHwxMjA3fDA%3D&ixlib=rb-4.1.0&q=60&w=500"
        ),
        "Carrots" to listOf(
            "https://images.unsplash.com/photo-1445282768818-728615cc910a?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1598170845058-32b9d6a5da37?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1582515073490-39981397c445?auto=format&fit=crop&w=500&q=80"
        ),
        "Milk" to listOf(
            "https://images.unsplash.com/photo-1563636619-e9143da7973b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1550583724-b2692b85b150?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1639151082235-406d8eb262b9?auto=format&fit=crop&w=500&q=80"
        ),
        "Curd" to listOf(
            "https://images.unsplash.com/photo-1571212515416-fef01fc43637?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1488477181946-6428a0291777?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1559561853-08451507cbe7?auto=format&fit=crop&w=500&q=80"
        ),
        "Butter" to listOf(
            "https://images.unsplash.com/photo-1589985270826-4b7bb135bc9d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1550583724-b2692b85b150?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1486297678162-eb2a19b0a32d?auto=format&fit=crop&w=500&q=80"
        ),
        "Cheese" to listOf(
            "https://images.unsplash.com/photo-1486297678162-eb2a19b0a32d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1552767059-ce182ead6c1b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1452195100486-9cc805987862?auto=format&fit=crop&w=500&q=80"
        ),
        "Bread" to listOf(
            "https://images.unsplash.com/photo-1509440159596-0249088772ff?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1549931319-a545dcf3bc73?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1585478259715-876acc5be8eb?auto=format&fit=crop&w=500&q=80"
        ),
        "Cakes" to listOf(
            "https://images.unsplash.com/photo-1578985545062-69928b1d9587?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1571115177098-24ec42ed204d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1464349095431-e9a21285b5f3?auto=format&fit=crop&w=500&q=80"
        ),
        "Biscuits" to listOf(
            "https://images.unsplash.com/photo-1558961363-fa8fdf82db35?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1499636136210-6f4ee915583e?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1557089706-68d02dbda277?auto=format&fit=crop&w=500&q=80"
        ),
        "Buns" to listOf(
            "https://images.unsplash.com/photo-1608198093002-ad4e005484e9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1555507036-ab1f4038808a?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1586444248902-2f64eddc13df?auto=format&fit=crop&w=500&q=80"
        ),

        // GADGETS
        "Android Mobiles" to listOf(
            "https://images.unsplash.com/photo-1511707171634-5f897ff02aa9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1592750475338-74b7b21085ab?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1512499617640-c74ae3a79d37?auto=format&fit=crop&w=500&q=80"
        ),
        "Smartphones" to listOf(
            "https://images.unsplash.com/photo-1511707171634-5f897ff02aa9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1598327105666-5b89351aff97?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1512499617640-c74ae3a79d37?auto=format&fit=crop&w=500&q=80"
        ),
        "Budget Mobiles" to listOf(
            "https://images.unsplash.com/photo-1592750475338-74b7b21085ab?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1511707171634-5f897ff02aa9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1598327105666-5b89351aff97?auto=format&fit=crop&w=500&q=80"
        ),
        "Wired Earphones" to listOf(
            "https://images.unsplash.com/photo-1505740420928-5e560c06d30e?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1606220945770-b5b6c2c55bf1?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1590658268037-6bf12165a8df?auto=format&fit=crop&w=500&q=80"
        ),
        "Wireless Earbuds" to listOf(
            "https://images.unsplash.com/photo-1606220945770-b5b6c2c55bf1?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1590658268037-6bf12165a8df?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1606841837239-c5a1a4a07af7?auto=format&fit=crop&w=500&q=80"
        ),
        "Headphones" to listOf(
            "https://images.unsplash.com/photo-1505740420928-5e560c06d30e?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1546435770-a3e426bf472b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1484704849700-f032a568e944?auto=format&fit=crop&w=500&q=80"
        ),
        "Fitness Watches" to listOf(
            "https://images.unsplash.com/photo-1523275335684-37898b6baf30?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1524805444758-089113d48a6d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1508685096489-7aacd43bd3b1?auto=format&fit=crop&w=500&q=80"
        ),
        "Bluetooth Watches" to listOf(
            "https://images.unsplash.com/photo-1523275335684-37898b6baf30?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1524805444758-089113d48a6d?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1508685096489-7aacd43bd3b1?auto=format&fit=crop&w=500&q=80"
        ),
        "Fast Chargers" to listOf(
            "https://images.unsplash.com/photo-1583863788434-e58a36330cf0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1591290619762-c588f7d7e4e6?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1609592806596-b43badaf6f5a?auto=format&fit=crop&w=500&q=80"
        ),
        "USB Chargers" to listOf(
            "https://images.unsplash.com/photo-1583863788434-e58a36330cf0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1591290619762-c588f7d7e4e6?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1609592806596-b43badaf6f5a?auto=format&fit=crop&w=500&q=80"
        ),
        "Wireless Chargers" to listOf(
            "https://images.unsplash.com/photo-1591290619762-c588f7d7e4e6?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1583863788434-e58a36330cf0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1609592806596-b43badaf6f5a?auto=format&fit=crop&w=500&q=80"
        ),

        // STATIONERY - images are selected to match each stationery product type
        "Long Notebooks" to listOf(
            "https://images.unsplash.com/photo-1531346878377-a5be20888e57?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1517842645767-c639042777db?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1544816155-12df9643f363?auto=format&fit=crop&w=500&q=80"
        ),
        "Small Notebooks" to listOf(
            "https://images.unsplash.com/photo-1544816155-12df9643f363?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1517842645767-c639042777db?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1531346878377-a5be20888e57?auto=format&fit=crop&w=500&q=80"
        ),
        "Drawing Books" to listOf(
            "https://images.unsplash.com/photo-1513364776144-60967b0f800f?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1455390582262-044cdead277a?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1503676260728-1c00da094a0b?auto=format&fit=crop&w=500&q=80"
        ),
        "Blue Pens" to listOf(
            "https://kmartau.mo.cloudinary.net/cfb98d56-4f8c-4e3b-9f68-710411d36c1f.jpg?tx=w_3840%2Ch_3840",
            "https://images.unsplash.com/photo-1583485088034-697b5bc54ccd?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1583485088034-697b5bc54ccd?auto=format&fit=crop&w=500&q=80"
        ),
        "Black Pens" to listOf(
            "https://static.winc.com.au/pi/ac/0b8f4800dad9e67e1c1e30866ae164f6f90939-1295188/large.jpg",
            "https://static.winc.com.au/pi/ac/0b8f4800dad9e67e1c1e30866ae164f6f90939-1295188/large.jpg",
            "https://static.winc.com.au/pi/ac/0b8f4800dad9e67e1c1e30866ae164f6f90939-1295188/large.jpg"
        ),
        "Gel Pens" to listOf(
            "https://paperpastries.com/cdn/shop/products/sarasamilkypens_397f77b5-85d1-4067-8f2f-aeb6cfe6238d_2048x.jpg?v=1589323827",
            "https://i5.walmartimages.com/seo/Pen-Gear-Retractable-Gel-Pen-7mm-Medium-Point-Assorted-Colors-12-Count_f4f9f129-261c-45c4-8ddf-416ed5b0397c.347cf4aaaf7c4e962aa19fe075e75d66.jpeg?odnBg=FFFFFF&odnHeight=768&odnWidth=768",
            "https://paperpastries.com/cdn/shop/products/sarasamilkypens_397f77b5-85d1-4067-8f2f-aeb6cfe6238d_2048x.jpg?v=1589323827"
        ),
        "Kids Bags" to listOf(
            "https://www.astersonline.com/cdn/shop/files/55254-00_1200x1200.jpg?v=1770530290",
            "https://m.media-amazon.com/images/I/617eOVim71L._AC_SL1024_.jpg",
            "https://images.unsplash.com/photo-1553062407-98eeb64c6a62?auto=format&fit=crop&w=500&q=80"
        ),
        "College Bags" to listOf(
            "https://m.media-amazon.com/images/I/71Yt3lsE9AL.jpg",
            "https://images.unsplash.com/photo-1553062407-98eeb64c6a62?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1581605405669-fcdf81165afa?auto=format&fit=crop&w=500&q=80"
        ),
        "Travel Bags" to listOf(
            "https://kns-live.cdn.aboutyou.cloud/images/689a50cae2023d7d5979bdfe4489e5ef.png?bg=FFFFFF&brightness=1&height=1547&impolicy=imdb-transparent-background&quality=75&width=1160",
            "https://m.media-amazon.com/images/I/71Yt3lsE9AL.jpg",
            "https://images.unsplash.com/photo-1581605405669-fcdf81165afa?auto=format&fit=crop&w=500&q=80"
        ),
        "Colour Pencils" to listOf(
            "https://cdn.prismacolored.com/cdn/10195/2026/03/20/Prismacolor-Scholar-Colored-Pencils-Art-Supplies-Perfect-for-Sketching-Drawing-Coloring-Assorted-60-CountOld-Packaging-4833293-569.jpg",
            "https://cdn.prismacolored.com/cdn/10195/2026/03/20/Prismacolor-Scholar-Colored-Pencils-Art-Supplies-Perfect-for-Sketching-Drawing-Coloring-Assorted-60-CountOld-Packaging-4833293-569.jpg",
            "https://cdn.prismacolored.com/cdn/10195/2026/03/20/Prismacolor-Scholar-Colored-Pencils-Art-Supplies-Perfect-for-Sketching-Drawing-Coloring-Assorted-60-CountOld-Packaging-4833293-569.jpg"
        ),
        "Drawing Pencils" to listOf(
            "https://castlearts.com/cdn/shop/products/12-Drawing-Pencils_04.jpg?v=1622223672&width=1500",
            "https://scooboo.in/cdn/shop/files/keyroad-drawing-pencils-scoobookeyroad6941288730330kr972271-264659.jpg?v=1712351402&width=1080",
            "https://castlearts.com/cdn/shop/products/12-Drawing-Pencils_04.jpg?v=1622223672&width=1500"
        ),
        "Pencil Kits" to listOf(
            "https://www.alrawnaq.qa/1988-large_default/keyroad-graphite-pencil-7pc-set-1pck.jpg",
            "https://castlearts.com/cdn/shop/products/12-Drawing-Pencils_04.jpg?v=1622223672&width=1500",
            "https://cdn.prismacolored.com/cdn/10195/2026/03/20/Prismacolor-Scholar-Colored-Pencils-Art-Supplies-Perfect-for-Sketching-Drawing-Coloring-Assorted-60-CountOld-Packaging-4833293-569.jpg"
        ),

        // HOME
        "Cookware Sets" to listOf(
            "https://images.unsplash.com/photo-1556911220-e15b29be8c8f?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556911220-bff31c812dba?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1584990347449-a9b3f3c1f8f6?auto=format&fit=crop&w=500&q=80"
        ),
        "Frying Pans" to listOf(
            "https://images.unsplash.com/photo-1556911220-e15b29be8c8f?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556911220-bff31c812dba?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1584990347449-a9b3f3c1f8f6?auto=format&fit=crop&w=500&q=80"
        ),
        "Pressure Cookers" to listOf(
            "https://images.unsplash.com/photo-1556911220-e15b29be8c8f?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556911220-bff31c812dba?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1584990347449-a9b3f3c1f8f6?auto=format&fit=crop&w=500&q=80"
        ),
        "Chairs" to listOf(
            "https://images.unsplash.com/photo-1503602642458-232111445657?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1598300056393-4aac492f4344?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1505693416388-ac5ce068fe85?auto=format&fit=crop&w=500&q=80"
        ),
        "Tables" to listOf(
            "https://images.unsplash.com/photo-1499933374294-4584851497cc?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1533090481720-856c6e3c1fdc?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1505693416388-ac5ce068fe85?auto=format&fit=crop&w=500&q=80"
        ),
        "Storage Units" to listOf(
            "https://images.unsplash.com/photo-1595428774223-ef52624120d2?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1558997519-83ea9252edf8?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1598300056393-4aac492f4344?auto=format&fit=crop&w=500&q=80"
        ),
        "Table Lamps" to listOf(
            "https://images.unsplash.com/photo-1507473885765-e6ed057f782c?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1513506003901-1e6a229e2d15?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1517999349371-c43520457b23?auto=format&fit=crop&w=500&q=80"
        ),
        "LED Lights" to listOf(
            "https://images.unsplash.com/photo-1507473885765-e6ed057f782c?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1513506003901-1e6a229e2d15?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1517999349371-c43520457b23?auto=format&fit=crop&w=500&q=80"
        ),
        "Decorative Lights" to listOf(
            "https://images.unsplash.com/photo-1513506003901-1e6a229e2d15?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1517999349371-c43520457b23?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1507473885765-e6ed057f782c?auto=format&fit=crop&w=500&q=80"
        ),
        "Bedsheets" to listOf(
            "https://images.unsplash.com/photo-1631049307264-da0ec9d70304?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1616594039964-ae9021a400a0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1616486338812-3dadae4b4ace?auto=format&fit=crop&w=500&q=80"
        ),
        "Pillow Covers" to listOf(
            "https://images.unsplash.com/photo-1631049307264-da0ec9d70304?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1616594039964-ae9021a400a0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1616486338812-3dadae4b4ace?auto=format&fit=crop&w=500&q=80"
        ),
        "Blankets" to listOf(
            "https://images.unsplash.com/photo-1616594039964-ae9021a400a0?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1631049307264-da0ec9d70304?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1616486338812-3dadae4b4ace?auto=format&fit=crop&w=500&q=80"
        ),

        // BEAUTY
        "Shampoos" to listOf(
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Conditioners" to listOf(
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Hair Oils" to listOf(
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Face Wash" to listOf(
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Face Creams" to listOf(
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Face Serums" to listOf(
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80"
        ),
        "Lipsticks" to listOf(
            "https://images.unsplash.com/photo-1586495777744-4413f21062fa?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1596462502278-27bfdc403348?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1522335789203-aabd1fc54bc9?auto=format&fit=crop&w=500&q=80"
        ),
        "Foundations" to listOf(
            "https://images.unsplash.com/photo-1596462502278-27bfdc403348?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1522335789203-aabd1fc54bc9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1586495777744-4413f21062fa?auto=format&fit=crop&w=500&q=80"
        ),
        "Kajal" to listOf(
            "https://images.unsplash.com/photo-1522335789203-aabd1fc54bc9?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1596462502278-27bfdc403348?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1586495777744-4413f21062fa?auto=format&fit=crop&w=500&q=80"
        ),
        "Moisturizers" to listOf(
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Sunscreens" to listOf(
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        ),
        "Body Lotions" to listOf(
            "https://images.unsplash.com/photo-1608248543803-ba4f8c70ae0b?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1556228720-195a672e8a03?auto=format&fit=crop&w=500&q=80",
            "https://images.unsplash.com/photo-1601049541289-9b1b7bbbfe19?auto=format&fit=crop&w=500&q=80"
        )
    )

    val imageUrls = imageUrlsByType[selectedType] ?: emptyList()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        TextButton(onClick = {
            when {
                selectedType.isNotEmpty() -> selectedType = ""
                selectedSubcategory.isNotEmpty() -> selectedSubcategory = ""
                else -> onBackClick()
            }
        }) {
            Text("← Back", color = Orange)
        }

        Text(
            when {
                selectedType.isNotEmpty() -> selectedType
                selectedSubcategory.isNotEmpty() -> selectedSubcategory
                else -> categoryName
            },
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold,
            color = Purple
        )

        Text("Explore our products!", color = Color.Gray)
        Spacer(Modifier.height(15.dp))

        when {
            selectedType.isNotEmpty() -> {
                val products = (productsByType[selectedType] ?: List(3) { index ->
                    "$selectedType - ${index + 1}" to (productPrice + index * 100)
                }).take(3)

                if (imageUrls.isEmpty()) {
                    Text("Images are not available for this product type.")
                } else {
                    products.forEachIndexed { index, product ->
                        val productName = product.first
                        val price = product.second
                        val imageUrl = imageUrls[index % imageUrls.size]

                        Card(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .clickable {
                                    onProductClick(CartItem(name = productName, price = price, category = categoryId, imageUrl = imageUrl))
                                },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncImage(
                                    model = imageUrl,
                                    contentDescription = productName,
                                    modifier = Modifier
                                        .size(110.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop
                                )

                                Spacer(Modifier.width(12.dp))

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        productName,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp
                                    )

                                    Text(
                                        "₹$price",
                                        color = Orange,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val savedInWishlist = wishlistItems.any { it.name == productName }
                                    TextButton(
                                        onClick = {
                                            onToggleWishlist(
                                                CartItem(
                                                    name = productName,
                                                    price = price,
                                                    category = categoryId,
                                                    imageUrl = imageUrl
                                                )
                                            )
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) {
                                        Text(if (savedInWishlist) "♥ Saved" else "♡ Add to Wishlist", color = Orange)
                                    }

                                    Button(
                                        onClick = {
                                            onAddToCart(
                                                CartItem(
                                                    name = productName,
                                                    price = price,
                                                    category = categoryId,
                                                    imageUrl = imageUrl
                                                )
                                            )
                                        }
                                    ) {
                                        Text("Add to Cart")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            selectedSubcategory.isNotEmpty() -> {
                productTypes.forEach { type ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clickable { selectedType = type },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                type,
                                Modifier.weight(1f),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Text("›", color = Orange, fontSize = 25.sp)
                        }
                    }
                }
            }

            else -> {
                subcategories.forEach { subcategory ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clickable {
                                selectedSubcategory = subcategory
                            },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                subcategory,
                                Modifier.weight(1f),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Text("›", color = Orange, fontSize = 25.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WishlistScreen(
    wishlistItems: List<CartItem>,
    onBackClick: () -> Unit,
    onRemove: (CartItem) -> Unit,
    onAddToCart: (CartItem) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBackClick) { Text("← Back", color = Orange) }
        Text("My Wishlist ♡", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Purple)
        Spacer(Modifier.height(12.dp))
        if (wishlistItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Your wishlist is empty. Save products using the heart icon.", color = Color.Gray, textAlign = TextAlign.Center)
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                wishlistItems.forEach { item ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), shape = RoundedCornerShape(14.dp)) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.imageUrl.isNotBlank()) {
                                AsyncImage(
                                    model = item.imageUrl,
                                    contentDescription = item.name,
                                    modifier = Modifier.size(88.dp).clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Box(Modifier.size(88.dp).background(Color(0xFFF1F1F5), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                    Text("♡", fontSize = 28.sp, color = Purple)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.SemiBold)
                                Text("₹${item.price}", color = Orange, fontWeight = FontWeight.Bold)
                                Row {
                                    TextButton(onClick = { onAddToCart(item) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Add to Cart") }
                                    TextButton(onClick = { onRemove(item) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Remove", color = Color.Red) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CartScreen(cartItems: MutableList<CartItem>, onBackClick: () -> Unit, onCheckoutClick: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("My Cart", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Purple)
        Button(onClick = onBackClick) { Text("Back to Home") }
        Spacer(Modifier.height(12.dp))
        if (cartItems.isEmpty()) Text("Your cart is empty")
        else {
            cartItems.forEachIndexed { index, item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(item.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Price: ₹${item.price}")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = {
                                if (item.quantity > 1) cartItems[index] = item.copy(quantity = item.quantity - 1)
                                else cartItems.removeAt(index)
                            }) { Text("-") }
                            Text("${item.quantity}", Modifier.padding(horizontal = 12.dp))
                            Button(onClick = { cartItems[index] = item.copy(quantity = item.quantity + 1) }) { Text("+") }
                            TextButton(onClick = { cartItems.removeAt(index) }) { Text("Remove", color = Color.Red) }
                        }
                        Text("Subtotal: ₹${item.price * item.quantity}")
                    }
                }
            }
            Text("Total Amount: ₹${cartItems.sumOf { it.price * it.quantity }}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Orange)
            Button(onClick = onCheckoutClick, Modifier.fillMaxWidth()) { Text("Proceed to Checkout") }
        }
    }
}

@Composable
fun CheckoutScreen(
    cartItems: List<CartItem>,
    onBackClick: () -> Unit,
    onPlaceOrder: (DeliveryDetails, (Boolean, String?) -> Unit) -> Unit
) {
    val user = FirebaseAuth.getInstance().currentUser
    var details by remember {
        mutableStateOf(DeliveryDetails(name = user?.displayName.orEmpty()))
    }
    var isSavingProfile by remember { mutableStateOf(false) }
    var isPlacingOrder by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }

    LaunchedEffect(user?.uid) {
        val uid = user?.uid ?: return@LaunchedEffect
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                details = DeliveryDetails(
                    name = doc.getString("deliveryName") ?: user.displayName.orEmpty(),
                    mobile = doc.getString("deliveryMobile") ?: "",
                    address = doc.getString("deliveryAddress") ?: "",
                    pinCode = doc.getString("deliveryPinCode") ?: ""
                )
            }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Checkout", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Purple)
        Spacer(Modifier.height(16.dp))
        Text("Delivery Details", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            details.name, { details = details.copy(name = it) },
            label = { Text("Customer Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            details.mobile, { if (it.length <= 10 && it.all(Char::isDigit)) details = details.copy(mobile = it) },
            label = { Text("Mobile Number") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true
        )
        OutlinedTextField(
            details.address, { details = details.copy(address = it) },
            label = { Text("Full Delivery Address") }, modifier = Modifier.fillMaxWidth(), minLines = 2
        )
        OutlinedTextField(
            details.pinCode, { if (it.length <= 6 && it.all(Char::isDigit)) details = details.copy(pinCode = it) },
            label = { Text("PIN Code") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true
        )
        Spacer(Modifier.height(18.dp))
        Text("Order Summary", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        cartItems.forEach { Text("${it.name} x ${it.quantity} = ₹${it.price * it.quantity}") }
        Text("Total: ₹${cartItems.sumOf { it.price * it.quantity }}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (errorMessage.isNotBlank()) Text(errorMessage, color = Color.Red)
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                when {
                    details.name.isBlank() -> errorMessage = "Enter customer name"
                    details.mobile.length != 10 -> errorMessage = "Enter a valid 10 digit mobile number"
                    details.address.isBlank() -> errorMessage = "Enter full delivery address"
                    details.pinCode.length != 6 -> errorMessage = "Enter a valid 6 digit PIN code"
                    cartItems.isEmpty() -> errorMessage = "Your cart is empty"
                    else -> {
                        errorMessage = ""
                        isPlacingOrder = true
                        val uid = user?.uid
                        if (uid == null) {
                            isPlacingOrder = false
                            errorMessage = "Please login again"
                        } else {
                            val profileData = mapOf(
                                "deliveryName" to details.name.trim(),
                                "deliveryMobile" to details.mobile,
                                "deliveryAddress" to details.address.trim(),
                                "deliveryPinCode" to details.pinCode
                            )
                            FirebaseFirestore.getInstance().collection("users").document(uid)
                                .set(profileData, SetOptions.merge())
                                .addOnSuccessListener {
                                    onPlaceOrder(details.copy(name = details.name.trim(), address = details.address.trim())) { success, error ->
                                        isPlacingOrder = false
                                        if (!success) errorMessage = error ?: "Order save failed"
                                    }
                                }
                                .addOnFailureListener {
                                    isPlacingOrder = false
                                    errorMessage = it.localizedMessage ?: "Could not save delivery details"
                                }
                        }
                    }
                }
            },
            enabled = !isPlacingOrder && !isSavingProfile,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (isPlacingOrder) "Placing Order..." else "Place Order") }
        TextButton(onClick = onBackClick) { Text("Back to Cart") }
    }
}

@Composable
fun OrderSuccessScreen(onContinueShopping: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("✅", fontSize = 70.sp)
        Text("Order Placed Successfully!", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Purple, textAlign = TextAlign.Center)
        Text("Thank you for shopping with QuickKart.", color = Color.Gray, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onContinueShopping, Modifier.fillMaxWidth()) { Text("Continue Shopping") }
    }
}

@Composable
fun OrderStatusTimeline(status: String, orderDate: String) {

    val stages = listOf("Ordered", "Processing", "Shipped", "Delivered")

    val currentIndex = when (status) {
        "Order Placed" -> 0
        "Processing" -> 1
        "Shipped" -> 2
        "Delivered" -> 3
        else -> 0
    }

    Column(Modifier.fillMaxWidth()) {

        Text(
            "ORDER TRACKING",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = Color.Gray
        )

        Spacer(Modifier.height(18.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            stages.forEachIndexed { index, stage ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        modifier = Modifier.size(32.dp),
                        shape = CircleShape,
                        color = if (index <= currentIndex)
                            Color(0xFF16865B)
                        else Color(0xFFE1E3E8)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                if (index < currentIndex) "✓" else "${index + 1}",
                                color = if (index <= currentIndex)
                                    Color.White else Color.DarkGray,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    Text(
                        stage,
                        fontSize = 9.sp,
                        color = if (index <= currentIndex)
                            Color(0xFF16865B) else Color.Gray,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        Spacer(Modifier.height(15.dp))

        Surface(
            color = Color(0xFFEAF6F0),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                when (status) {
                    "Order Placed" -> "✓ Your order has been placed!"
                    "Processing" -> "✓ Your order is being processed!"
                    "Shipped" -> "✓ Your order has been shipped!"
                    "Delivered" -> "✓ Your order has been delivered!"
                    else -> status
                },
                Modifier.padding(12.dp),
                color = Color(0xFF16865B),
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun getProductImageUrl(name: String): String {
    val imageId = when {
        name.contains("Apple", true) -> "photo-1560806887-1e4cd0b6cbd6"
        name.contains("Banana", true) -> "photo-1571771894821-ce9b6c11b08e"
        name.contains("Milk", true) -> "photo-1563636619-e9143da7973b"
        name.contains("Bread", true) -> "photo-1509440159596-0249088772ff"

        name.contains("Smartphone", true) -> "photo-1511707171634-5f897ff02aa9"
        name.contains("Earphones", true) -> "photo-1505740420928-5e560c06d30e"
        name.contains("Watch", true) -> "photo-1523275335684-37898b6baf30"
        name.contains("Charger", true) -> "photo-1583863788434-e58a36330cf0"

        name.contains("Notebook", true) -> "photo-1531346878377-a5be20888e57"
        name.contains("Pen", true) -> "photo-1583485088034-697b5bc54ccd"
        name.contains("Pencil", true) -> "photo-1513364776144-60967b0f800f"
        name.contains("School Bag", true) -> "photo-1553062407-98eeb64c6a62"

        name.contains("T-Shirt", true) -> "photo-1521572163474-6864f9cf17ab"
        name.contains("Shoes", true) -> "photo-1542291026-7eec264c27ff"
        name.contains("Handbag", true) -> "photo-1584917865442-de89df76afd3"
        name.contains("Jacket", true) -> "photo-1551028719-00167b16eac5"

        name.contains("Cookware", true) -> "photo-1556911220-e15b29be8c8f"
        name.contains("Chair", true) -> "photo-1503602642458-232111445657"
        name.contains("Lamp", true) -> "photo-1507473885765-e6ed057f782c"
        name.contains("Bedsheet", true) -> "photo-1631049307264-da0ec9d70304"

        name.contains("Shampoo", true) -> "photo-1608248543803-ba4f8c70ae0b"
        name.contains("Face Wash", true) -> "photo-1556228720-195a672e8a03"
        name.contains("Lipstick", true) -> "photo-1586495777744-4413f21062fa"
        name.contains("Moisturizer", true) -> "photo-1601049541289-9b1b7bbbfe19"

        else -> "photo-1542291026-7eec264c27ff"
    }

    return "https://images.unsplash.com/$imageId?auto=format&fit=crop&w=200&q=80"
}

@Composable
fun MyOrdersScreen(
    orders: List<Order>,
    onBackClick: () -> Unit,
    onCancelOrder: (Order) -> Unit
) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            "My Orders",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = Purple
        )

        Spacer(Modifier.height(18.dp))

        if (orders.isEmpty()) {
            Text("No orders yet!", color = Color.Gray)
        } else {
            orders.forEach { order ->

                Card(
                    Modifier.fillMaxWidth().padding(bottom = 15.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    ),
                    elevation = CardDefaults.cardElevation(3.dp)
                ) {
                    Column(Modifier.padding(16.dp)) {

                        Text(
                            "ORDER #${order.orderId}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = Purple
                        )

                        Spacer(Modifier.height(15.dp))

                        OrderStatusTimeline(
                            status = order.status,
                            orderDate = order.orderDate
                        )

                        HorizontalDivider(
                            Modifier.padding(vertical = 15.dp)
                        )

                        Text("Delivery Address", fontWeight = FontWeight.Bold)
                        Text(order.address, color = Color.Gray)

                        if (order.deliveryMobile.isNotBlank()) {
                            Text("Mobile: ${order.deliveryMobile}")
                        }

                        if (order.pinCode.isNotBlank()) {
                            Text("PIN Code: ${order.pinCode}")
                        }

                        Spacer(Modifier.height(12.dp))

                        Text("Order Items", fontWeight = FontWeight.Bold)

                        order.items.forEach { item ->

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = Color(0xFFF8F8FC)
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {

                                    AsyncImage(
                                        model = item.imageUrl.ifBlank { getProductImageUrl(item.name) },
                                        contentDescription = item.name,
                                        modifier = Modifier
                                            .size(65.dp)
                                            .clip(RoundedCornerShape(10.dp)),
                                        contentScale = ContentScale.Crop
                                    )

                                    Spacer(Modifier.width(12.dp))

                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            item.name,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp
                                        )

                                        Text(
                                            "Quantity: ${item.quantity}",
                                            color = Color.Gray,
                                            fontSize = 13.sp
                                        )
                                    }

                                    Text(
                                        "₹${item.price * item.quantity}",
                                        fontWeight = FontWeight.Bold,
                                        color = Orange
                                    )
                                }
                            }
                        }

                        HorizontalDivider(
                            Modifier.padding(vertical = 12.dp)
                        )

                        if (order.status == "Order Placed") {
                            Spacer(Modifier.height(12.dp))

                            OutlinedButton(
                                onClick = { onCancelOrder(order) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color.Red
                                )
                            ) {
                                Text("Cancel Order")
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = onBackClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back")
        }
    }
}


@Composable
fun AdminOrdersScreen(
    orders: List<Order>,
    loadError: String,
    onBackClick: () -> Unit,
    onStatusUpdate: (Order, String, (Boolean, String?) -> Unit) -> Unit
) {
    val statuses = listOf("Order Placed", "Processing", "Shipped", "Delivered")
    var message by remember { mutableStateOf("") }
    var updatingOrderId by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Admin Dashboard", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Purple)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Purple)) {
            Column(Modifier.padding(18.dp)) {
                Text("Total Orders", color = Color.White)
                Text("${orders.size}", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Manage Customer Orders", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (loadError.isNotBlank()) Text(loadError, color = Color.Red)
        else if (orders.isEmpty()) Text("No orders found.", color = Color.Gray)
        else orders.forEach { order ->
            var expanded by remember(order.orderId, order.customerId) { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth().padding(vertical = 7.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(15.dp)) {
                    Text("Order #${order.orderId}", fontWeight = FontWeight.Bold, color = Purple)
                    Text("Customer Name: ${order.customerName}")
                    Text("Customer Email: ${order.customerEmail}")
                    Text("Customer Mobile: ${order.deliveryMobile.ifBlank { "Not provided" }}")
                    Text("Customer ID: ${order.customerId}")
                    Text("Order Date: ${order.orderDate}")
                    Text("Delivery Address: ${order.address}")
                    Text("PIN Code: ${order.pinCode.ifBlank { "Not provided" }}")
                    Spacer(Modifier.height(7.dp))
                    Text("Items:", fontWeight = FontWeight.Bold)
                    order.items.forEach { Text("${it.name} x ${it.quantity}") }
                    Text("Total: ₹${order.total}", fontWeight = FontWeight.Bold, color = Orange)
                    Text("Current Status: ${order.status}", fontWeight = FontWeight.SemiBold)
                    Box {
                        OutlinedButton(onClick = { expanded = true }, enabled = updatingOrderId != order.orderId) {
                            Text(if (updatingOrderId == order.orderId) "Updating..." else "Change Status")
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            statuses.forEach { status ->
                                DropdownMenuItem(
                                    text = { Text(status) },
                                    onClick = {
                                        expanded = false
                                        updatingOrderId = order.orderId
                                        message = ""
                                        onStatusUpdate(order, status) { success, error ->
                                            updatingOrderId = ""
                                            message = if (success) "Status updated successfully" else error ?: "Update failed"
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = Purple)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onBackClick) { Text("Back to Home") }
    }
}