#include "../../windows/runner/video_header_policy.h"
#include <cassert>
int main() {
  using namespace phonecam;
  constexpr unsigned magic=0x50434C31;
  // EOF during start/reconfiguration must lead to reconnect, not a permanent decoder stop.
  assert(EvaluateVideoHeader(false,0,0,0,0,0,magic,2)==VideoHeaderStatus::incomplete);
  assert(EvaluateVideoHeader(false,magic,2,3840,0,0,magic,2)==VideoHeaderStatus::incomplete);
  assert(EvaluateVideoHeader(true,magic,2,3840,2160,120,magic,2)==VideoHeaderStatus::ready);
  assert(EvaluateVideoHeader(true,magic,2,1280,720,30,magic,2)==VideoHeaderStatus::ready);
  assert(EvaluateVideoHeader(true,0,2,1280,720,30,magic,2)==VideoHeaderStatus::unsupported);
  assert(EvaluateVideoHeader(true,magic,3,1280,720,30,magic,2)==VideoHeaderStatus::unsupported);
  assert(EvaluateVideoHeader(true,magic,2,7680,4320,120,magic,2)==VideoHeaderStatus::unsupported);
  assert(EvaluateVideoHeader(true,magic,2,1921,1080,60,magic,2)==VideoHeaderStatus::unsupported);
  assert(EvaluateVideoHeader(true,magic,2,1920,1080,240,magic,2)==VideoHeaderStatus::unsupported);
  assert(EvaluateVideoHeader(true,magic,3,3840,2160,120,magic,3)==VideoHeaderStatus::ready);
  assert(EvaluateVideoHeader(true,magic,4,1280,720,30,magic,3)==VideoHeaderStatus::unsupported);
}
