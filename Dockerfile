# 二开推荐阅读[如何提高项目构建效率](https://developers.weixin.qq.com/miniprogram/dev/wxcloudrun/src/scene/build/speed.html)
# 选择构建用基础镜像。如需更换，请到[dockerhub官方仓库](https://hub.docker.com/_/java?tab=tags)自行选择后替换。
FROM maven:3.9.9-eclipse-temurin-11 AS build

# 指定构建过程中的工作目录
WORKDIR /app

# 发布前单独完成测试（见 README）；云托管构建只复制生产源码和资源。
COPY src/main /app/src/main

# 将pom.xml文件，拷贝到工作目录下
COPY settings.xml pom.xml /app/

# 只编译和打包生产 JAR，不编译或执行测试；依赖仍使用项目的 Maven 镜像配置。
RUN mvn -B -s /app/settings.xml -f /app/pom.xml -Dmaven.test.skip=true clean package

# Java 11 运行时镜像包含 JRE 和 HTTPS 根证书，与 Maven 编译版本一致。
FROM eclipse-temurin:11-jre-jammy

# 指定运行时的工作目录
WORKDIR /app

# 将构建产物jar包拷贝到运行时目录中
COPY --from=build /app/target/*.jar .

# 暴露端口
# 此处端口必须与「服务设置」-「流水线」以及「手动上传代码包」部署时填写的端口一致，否则会部署失败。
EXPOSE 80

# 执行启动命令.
# 写多行独立的CMD命令是错误写法！只有最后一行CMD命令会被执行，之前的都会被忽略，导致业务报错。
# 请参考[Docker官方文档之CMD命令](https://docs.docker.com/engine/reference/builder/#cmd)
CMD ["java", "-Duser.timezone=Asia/Shanghai", "-jar", "/app/springboot-wxcloudrun-1.0.jar"]
