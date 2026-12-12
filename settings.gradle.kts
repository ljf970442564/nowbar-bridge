pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        // GitHub runner 到上面三个源经常间歇性解析失败（同一个插件版本四次里成一次），
        // 多挂两个镜像：只要有一个能返回就够了。
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "NowBarBridge"
include(":app")
