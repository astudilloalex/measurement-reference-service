pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
rootProject.name = "measurement-reference-service"
val shared = System.getenv("API_RESPONSE_CHECKOUT") ?: ".deps/fbcca024bbd9c61d5fc2dd877355ce1823316638"
includeBuild("$shared/api-response")
