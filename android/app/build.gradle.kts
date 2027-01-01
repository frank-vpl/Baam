import org.jetbrains.kotlin.gradle.dsl.JvmTarget
plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
android {
 namespace = "org.baam.messenger"
 compileSdk = 37
 defaultConfig {
  applicationId = "org.baam.messenger"
  minSdk = 23
  targetSdk = 37
  versionCode = providers.gradleProperty("VERSION_CODE").map { it.toInt() }.getOrElse(1)
  versionName = providers.gradleProperty("VERSION_NAME").getOrElse("0.2.1")
  buildConfigField("String", "DEFAULT_SERVER", quoted(providers.gradleProperty("SERVER_URL").getOrElse("https://app.ccloudtvapp.com")))
  buildConfigField("String", "FIREBASE_APP_ID", quoted(providers.gradleProperty("FIREBASE_APP_ID").getOrElse("")))
  buildConfigField("String", "FIREBASE_API_KEY", quoted(providers.gradleProperty("FIREBASE_API_KEY").getOrElse("")))
  buildConfigField("String", "FIREBASE_PROJECT_ID", quoted(providers.gradleProperty("FIREBASE_PROJECT_ID").getOrElse("")))
 }
 flavorDimensions += "push"
 productFlavors { create("foss") { dimension = "push" }; create("gms") { dimension = "push" } }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 buildTypes { release { isMinifyEnabled = false } }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
dependencies {
 val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
 implementation(composeBom)
 implementation("androidx.activity:activity-compose:1.10.1")
 implementation("androidx.compose.ui:ui")
 implementation("androidx.compose.ui:ui-tooling-preview")
 implementation("androidx.compose.foundation:foundation")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
 implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
 implementation("androidx.work:work-runtime-ktx:2.10.1")
 implementation("com.squareup.okhttp3:okhttp:4.12.0")
 implementation("io.coil-kt:coil-compose:2.7.0")
 implementation("androidx.media3:media3-exoplayer:1.5.1")
 implementation("androidx.media3:media3-ui:1.5.1")
 implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
 "gmsImplementation"("com.google.firebase:firebase-messaging:24.1.1")
 "gmsImplementation"("com.google.android.gms:play-services-base:18.6.0")
 debugImplementation("androidx.compose.ui:ui-tooling")
}
