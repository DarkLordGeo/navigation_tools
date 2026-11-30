// Desktop-only tool: builds the GraphHopper routing graph the app loads read-only.
// Android cannot import .osm.pbf itself (GraphHopper's OSM reader needs javax.xml.stream).
// The version must match the graphhopper-core version in app/build.gradle.kts.
plugins { java; application }
repositories { mavenCentral() }
dependencies {
    implementation("com.graphhopper:graphhopper-reader-osm:1.0")
    implementation("org.slf4j:slf4j-simple:1.7.30")
}
application { mainClass.set("BuildGraph") }
java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
tasks.named<JavaExec>("run") { maxHeapSize = "3g" }
