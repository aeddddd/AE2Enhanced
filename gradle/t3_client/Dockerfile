FROM ae2e/dev:jdk8-25
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      xvfb x11-utils x11-xserver-utils mesa-utils libgl1-mesa-dri \
      libx11-6 libxext6 libxrandr2 libxcursor1 libxi6 libxxf86vm1 \
      libxinerama1 libxrender1 libopenal1 libasound2t64 \
 && rm -rf /var/lib/apt/lists/*
