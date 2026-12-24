#include "../../windows/runner/nv12_transform.h"

#include <cassert>
#include <iostream>
#include <random>
#include <utility>

using namespace phonecam;

// Independent scalar oracle retained from the preceding implementation.
static std::vector<std::uint8_t> Reference(const std::uint8_t* source,
    std::uint32_t width, std::uint32_t height, int orientation, bool mirror) {
  const int r = ((orientation % 360) + 360) % 360;
  const bool swap = r == 90 || r == 270;
  const auto ow = swap ? height : width, oh = swap ? width : height;
  std::vector<std::uint8_t> out(static_cast<std::size_t>(ow) * oh * 3 / 2);
  auto inverse = [r,mirror](std::uint32_t x, std::uint32_t y,
      std::uint32_t w, std::uint32_t h, std::uint32_t out_w) {
    const auto xx = mirror ? out_w - 1 - x : x;
    switch (r) {
      case 90: return std::pair<std::uint32_t,std::uint32_t>{y,h-1-xx};
      case 180: return std::pair<std::uint32_t,std::uint32_t>{w-1-xx,h-1-y};
      case 270: return std::pair<std::uint32_t,std::uint32_t>{w-1-y,xx};
      default: return std::pair<std::uint32_t,std::uint32_t>{xx,y};
    }
  };
  for (std::uint32_t y=0;y<oh;++y) for (std::uint32_t x=0;x<ow;++x) {
    auto [sx,sy]=inverse(x,y,width,height,ow);
    out[static_cast<std::size_t>(y)*ow+x]=source[static_cast<std::size_t>(sy)*width+sx];
  }
  const auto pixels=static_cast<std::size_t>(width)*height;
  for (std::uint32_t y=0;y<oh/2;++y) for (std::uint32_t x=0;x<ow/2;++x) {
    auto [sx,sy]=inverse(x,y,width/2,height/2,ow/2);
    for (int c=0;c<2;++c) out[pixels+(static_cast<std::size_t>(y)*(ow/2)+x)*2+c]=
        source[pixels+(static_cast<std::size_t>(sy)*(width/2)+sx)*2+c];
  }
  return out;
}

int main() {
  // Known 4x2 image checks handedness and that U/V are never swapped.
  const std::vector<std::uint8_t> small{0,1,2,3,4,5,6,7,10,11,20,21};
  std::vector<std::uint8_t> scratch;
  std::uint32_t ow=0,oh=0;
  TransformNv12Into(small.data(),4,2,90,false,scratch,&ow,&oh);
  assert(ow==2 && oh==4);
  assert((scratch==std::vector<std::uint8_t>{4,0,5,1,6,2,7,3,10,11,20,21}));
  TransformNv12Into(small.data(),4,2,180,false,scratch,&ow,&oh);
  assert((scratch==std::vector<std::uint8_t>{7,6,5,4,3,2,1,0,20,21,10,11}));
  TransformNv12Into(small.data(),4,2,270,false,scratch,&ow,&oh);
  assert((scratch==std::vector<std::uint8_t>{3,7,2,6,1,5,0,4,20,21,10,11}));
  TransformNv12Into(small.data(),4,2,0,true,scratch,&ow,&oh);
  assert((scratch==std::vector<std::uint8_t>{3,2,1,0,7,6,5,4,20,21,10,11}));

  std::mt19937 random(9137);
  int cases=4;
  // Partial tiles, rectangular/portrait images, all offered stream sizes, and
  // every orientation/mirror pair must match the old pixels byte-for-byte.
  for (const auto& [w,h] : std::vector<std::pair<std::uint32_t,std::uint32_t>>{
      {2,2},{4,2},{6,10},{30,34},{34,30},{64,66},{1280,720},
      {1920,1080},{3840,2160},{2160,3840}}) {
    std::vector<std::uint8_t> input(static_cast<std::size_t>(w)*h*3/2);
    for (auto& b:input)b=static_cast<std::uint8_t>(random());
    for (int r:{0,90,180,270}) for (bool mirror:{false,true}) {
      TransformNv12Into(input.data(),w,h,r,mirror,scratch,&ow,&oh);
      assert(ow==((r==90||r==270)?h:w));
      assert(oh==((r==90||r==270)?w:h));
      assert(scratch==Reference(input.data(),w,h,r,mirror));
      auto* allocation=scratch.data();
      const auto capacity=scratch.capacity();
      TransformNv12Into(input.data(),w,h,r,mirror,scratch,&ow,&oh);
      assert(allocation==scratch.data() && capacity==scratch.capacity());
      assert(scratch==Reference(input.data(),w,h,r,mirror));
      ++cases;
    }
  }
  for (int r:{-270,-90,360,450,45}) for (bool mirror:{false,true}) {
    TransformNv12Into(small.data(),4,2,r,mirror,scratch,&ow,&oh);
    assert(scratch==Reference(small.data(),4,2,r,mirror));
    ++cases;
  }
  assert(!Nv12NeedsTransform(0,false));
  assert(!Nv12NeedsTransform(360,false));
  assert(Nv12NeedsTransform(0,true));
  assert(Nv12NeedsTransform(90,false));
  assert(Nv12IsPacked(3840,2160,3840,2160));
  assert(!Nv12IsPacked(3840,2160,4096,2160));
  assert(!Nv12IsPacked(1920,1080,1920,1088));
  assert(!Nv12IsPacked(1920,1080,2048,1088));
  std::cout<<"nv12_transform: "<<cases<<" pixel cases and buffer/dispatch checks passed\n";
  return 0;
}
