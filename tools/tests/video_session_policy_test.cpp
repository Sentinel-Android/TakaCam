#include "../../windows/runner/video_session_policy.h"
#include <cassert>
int main() {
 using namespace phonecam;
 assert(CanResumeVideoSession(true,true,"host-a","host-a"));
 assert(!CanResumeVideoSession(false,true,"host-a","host-a"));
 assert(!CanResumeVideoSession(true,false,"host-a","host-a"));
 assert(!CanResumeVideoSession(true,true,"host-a","host-b"));
 assert(CanResumeVideoSession(true,true,"",""));
 assert(!CanResumeVideoSession(false,true,"",""));
 assert(!CanResumeVideoSession(true,false,"",""));
 assert(!ValidVideoServiceIdentityLength(0));
 assert(ValidVideoServiceIdentityLength(36));
 assert(ValidVideoServiceIdentityLength(128));
 assert(!ValidVideoServiceIdentityLength(129));
}
