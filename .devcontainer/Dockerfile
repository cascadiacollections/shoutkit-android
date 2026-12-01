FROM mcr.microsoft.com/devcontainers/java:25@sha256:c422a8ff26dfdc23d05cabe5ffd8bb076f34efd4bb08ce71a4db17bd69f21f17

ARG ANDROID_SDK_VERSION=11076708
ARG ANDROID_BUILD_TOOLS=37.0.0
ARG ANDROID_PLATFORM=android-37.1

ENV ANDROID_HOME=/usr/local/android-sdk
ENV PATH="${ANDROID_HOME}/cmdline-tools/latest/bin:${ANDROID_HOME}/platform-tools:${PATH}"

# Install Android command-line tools
RUN mkdir -p ${ANDROID_HOME}/cmdline-tools \
    && curl -fsSL "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_SDK_VERSION}_latest.zip" -o /tmp/cmdtools.zip \
    && unzip -q /tmp/cmdtools.zip -d ${ANDROID_HOME}/cmdline-tools \
    && mv ${ANDROID_HOME}/cmdline-tools/cmdline-tools ${ANDROID_HOME}/cmdline-tools/latest \
    && rm /tmp/cmdtools.zip

# Accept licenses, install SDK components, and grant ownership to vscode
RUN (yes || true) | sdkmanager --licenses > /dev/null \
    && sdkmanager --install \
        "platforms;${ANDROID_PLATFORM}" \
        "build-tools;${ANDROID_BUILD_TOOLS}" \
        "platform-tools" \
    && chown -R vscode:vscode ${ANDROID_HOME}
